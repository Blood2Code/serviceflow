package uz.devid.serviceflow.starter;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.lang.reflect.Proxy;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

/**
 * Switches itself on when {@code serviceflow.collector-url} is set and does nothing otherwise,
 * so adding the dependency to a project that has not configured it changes nothing.
 */
@AutoConfiguration
@EnableConfigurationProperties(ServiceflowProperties.class)
@ConditionalOnExpression("'${serviceflow.collector-url:}' != '' and ${serviceflow.enabled:true}")
public class ServiceflowAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ServiceflowAutoConfiguration.class);

    @Bean
    Masker serviceflowMasker(ServiceflowProperties props) {
        if (!props.droppedDefaultFields().isEmpty()) {
            log.warn("serviceflow: serviceflow.masked-fields replaces the built-in list and no longer masks {}. "
                    + "To add names without losing these, use serviceflow.additional-masked-fields instead.", props.droppedDefaultFields());
        }
        if (!props.droppedDefaultHeaders().isEmpty()) {
            log.warn("serviceflow: serviceflow.masked-headers replaces the built-in list and no longer masks {}. "
                    + "Use serviceflow.additional-masked-headers to add headers.", props.droppedDefaultHeaders());
        }
        return new Masker(props.effectiveMaskedFields(), props.effectiveMaskedHeaders());
    }

    @Bean(destroyMethod = "close")
    FlowSender serviceflowSender(ServiceflowProperties props, Environment env) {
        String service = serviceName(props, env);
        log.info("serviceflow: recording as '{}' and sending to {}", service, props.getCollectorUrl());
        return new FlowSender(props, service);
    }

    static String serviceName(ServiceflowProperties props, Environment env) {
        return props.getServiceName() != null && !props.getServiceName().isBlank()
                ? props.getServiceName()
                : env.getProperty("spring.application.name", "application");
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${serviceflow.collector-url:}' != '' and ${serviceflow.enabled:true}")
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.filter.OncePerRequestFilter")
    static class Inbound {

        @Bean
        FilterRegistrationBean<ServiceflowFilter> serviceflowFilter(
                ServiceflowProperties props, FlowSender sender, Masker masker, Environment env) {
            ServiceflowFilter filter = new ServiceflowFilter(props, serviceName(props, env), sender, masker);
            FilterRegistrationBean<ServiceflowFilter> registration = new FilterRegistrationBean<>(filter);
            registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST, DispatcherType.ASYNC));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
            return registration;
        }
    }

    /**
     * Outbound calls are hooked through Spring Boot's RestTemplateCustomizer / RestClientCustomizer, which every Spring
     * app already applies to the builders it creates. Boot 4 moved both interfaces to another package, so they are
     * implemented with a proxy found by name at runtime: one jar works on Boot 3 and Boot 4.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${serviceflow.collector-url:}' != '' and ${serviceflow.enabled:true}")
    @ConditionalOnClass(name = "org.springframework.web.client.RestTemplate")
    static class Outbound {

        @Bean
        ServiceflowClientInterceptor serviceflowClientInterceptor(
                ServiceflowProperties props, FlowSender sender, Masker masker, Environment env) {
            return new ServiceflowClientInterceptor(props, serviceName(props, env), sender, masker);
        }

        @Bean
        @ConditionalOnClass(name = "org.springframework.boot.web.client.RestTemplateCustomizer")
        static FactoryBean<Object> serviceflowRestTemplateCustomizerBoot3(ObjectProvider<ServiceflowClientInterceptor> i) {
            return new CustomizerFactory("org.springframework.boot.web.client.RestTemplateCustomizer", i);
        }

        @Bean
        @ConditionalOnClass(name = "org.springframework.boot.restclient.RestTemplateCustomizer")
        static FactoryBean<Object> serviceflowRestTemplateCustomizerBoot4(ObjectProvider<ServiceflowClientInterceptor> i) {
            return new CustomizerFactory("org.springframework.boot.restclient.RestTemplateCustomizer", i);
        }

        @Bean
        @ConditionalOnClass(name = "org.springframework.boot.web.client.RestClientCustomizer")
        static FactoryBean<Object> serviceflowRestClientCustomizerBoot3(ObjectProvider<ServiceflowClientInterceptor> i) {
            return new CustomizerFactory("org.springframework.boot.web.client.RestClientCustomizer", i);
        }

        @Bean
        @ConditionalOnClass(name = "org.springframework.boot.restclient.RestClientCustomizer")
        static FactoryBean<Object> serviceflowRestClientCustomizerBoot4(ObjectProvider<ServiceflowClientInterceptor> i) {
            return new CustomizerFactory("org.springframework.boot.restclient.RestClientCustomizer", i);
        }
    }

    /** A customizer of the given Boot interface that adds the interceptor to whatever it is handed. */
    static final class CustomizerFactory implements FactoryBean<Object> {
        private final Class<?> type;
        private final ObjectProvider<ServiceflowClientInterceptor> interceptor;
        private final Object proxy;

        CustomizerFactory(String interfaceName, ObjectProvider<ServiceflowClientInterceptor> interceptor) {
            this.interceptor = interceptor;
            ClassLoader loader = ServiceflowAutoConfiguration.class.getClassLoader();
            this.type = ClassUtils.resolveClassName(interfaceName, loader);
            this.proxy = Proxy.newProxyInstance(loader, new Class<?>[] {type}, (self, method, args) -> {
                if ("customize".equals(method.getName()) && args != null && args.length == 1) {
                    apply(args[0]);
                    return null;
                }
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    case "toString" -> "serviceflow " + type.getSimpleName();
                    default -> null;
                };
            });
        }

        private void apply(Object target) {
            ServiceflowClientInterceptor i = interceptor.getObject();
            if (target instanceof RestTemplate restTemplate) {
                if (!restTemplate.getInterceptors().contains(i)) {
                    restTemplate.getInterceptors().add(i);
                }
            } else if (target instanceof RestClient.Builder builder) {
                builder.requestInterceptor(i);
            }
        }

        @Override
        public Object getObject() {
            return proxy;
        }

        @Override
        public Class<?> getObjectType() {
            return type;
        }
    }
}
