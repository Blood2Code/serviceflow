package uz.devid.serviceflow.starter;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import javax.sql.DataSource;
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
import uz.devid.serviceflow.starter.embedded.EmbeddedProperties;
import uz.devid.serviceflow.starter.embedded.EmbeddedUiFilter;
import uz.devid.serviceflow.starter.embedded.EventStore;
import uz.devid.serviceflow.starter.embedded.Retention;
import uz.devid.serviceflow.starter.embedded.StoreFactory;
import org.springframework.web.client.RestTemplate;

/**
 * Switches itself on when {@code serviceflow.collector-url} is set and does nothing otherwise,
 * so adding the dependency to a project that has not configured it changes nothing.
 */
@AutoConfiguration
@EnableConfigurationProperties(ServiceflowProperties.class)
@ConditionalOnExpression(ServiceflowAutoConfiguration.ACTIVE)
public class ServiceflowAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ServiceflowAutoConfiguration.class);

    /** Records when a collector is configured or the embedded view is on, unless switched off with serviceflow.enabled=false. */
    static final String ACTIVE = "${serviceflow.enabled:true} and ('${serviceflow.collector-url:}' != '' or ${serviceflow.embedded.enabled:false})";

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
    FlowSender serviceflowSender(ServiceflowProperties props, Environment env, ObjectProvider<EventStore> store) {
        String service = serviceName(props, env);
        EventStore local = store.getIfAvailable();
        if (local != null) {
            log.info("serviceflow: recording as '{}' into {}; map at {}", service, local.describe(), props.getEmbedded().normalizedPath());
            return new FlowSender(props, service, local::save);
        }
        log.info("serviceflow: recording as '{}' and sending to {}", service, props.getCollectorUrl());
        return new FlowSender(props, service);
    }

    /** The embedded view: its own storage, a page and an API at serviceflow.embedded.path. Needs a read key. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression(ACTIVE + " and ${serviceflow.embedded.enabled:false}")
    static class Embedded {

        @Bean(destroyMethod = "close")
        EventStore serviceflowEventStore(ServiceflowProperties props, ObjectProvider<DataSource> appDataSource) {
            EventStore store = StoreFactory.create(props.getEmbedded(), appDataSource);
            log.info("serviceflow: embedded storage is {}", store.describe());
            return store;
        }

        @Bean(destroyMethod = "close")
        Retention serviceflowRetention(ServiceflowProperties props, EventStore store) {
            return new Retention(store, props.getEmbedded().getRetention());
        }

        @Bean
        @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
        @ConditionalOnClass(name = "org.springframework.web.filter.OncePerRequestFilter")
        FilterRegistrationBean<EmbeddedUiFilter> serviceflowEmbeddedUi(ServiceflowProperties props, EventStore store) {
            String key = props.getEmbedded().getReadKey();
            String base = props.getEmbedded().normalizedPath();
            FilterRegistrationBean<EmbeddedUiFilter> registration = new FilterRegistrationBean<>(
                    new EmbeddedUiFilter(base, key == null ? "" : key, store));
            if (EmbeddedProperties.weakKey(key)) {
                log.error("serviceflow: serviceflow.embedded.read-key must be set, at least 16 characters and not a placeholder, so {} stays closed (events are still recorded)", base);
                registration.setEnabled(false);
            }
            registration.addUrlPatterns(base, base + "/*");
            registration.setDispatcherTypes(EnumSet.of(DispatcherType.REQUEST));
            // before the recording filter (so these requests are not recorded) and before Spring Security
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
            return registration;
        }
    }

    static String serviceName(ServiceflowProperties props, Environment env) {
        return props.getServiceName() != null && !props.getServiceName().isBlank()
                ? props.getServiceName()
                : env.getProperty("spring.application.name", "application");
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression(ACTIVE)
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
    @ConditionalOnExpression(ACTIVE)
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
