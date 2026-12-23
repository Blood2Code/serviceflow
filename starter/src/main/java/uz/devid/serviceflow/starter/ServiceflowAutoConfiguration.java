package uz.devid.serviceflow.starter;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.client.RestTemplateCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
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

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${serviceflow.collector-url:}' != '' and ${serviceflow.enabled:true}")
    @ConditionalOnClass(RestTemplate.class)
    static class OutboundRestTemplate {

        @Bean
        RestTemplateCustomizer serviceflowRestTemplateCustomizer(
                ServiceflowProperties props, FlowSender sender, Masker masker, Environment env) {
            ServiceflowClientInterceptor interceptor =
                    new ServiceflowClientInterceptor(props, serviceName(props, env), sender, masker);
            return restTemplate -> restTemplate.getInterceptors().add(interceptor);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression("'${serviceflow.collector-url:}' != '' and ${serviceflow.enabled:true}")
    @ConditionalOnClass(name = "org.springframework.web.client.RestClient")
    static class OutboundRestClient {

        @Bean
        org.springframework.boot.web.client.RestClientCustomizer serviceflowRestClientCustomizer(
                ServiceflowProperties props, FlowSender sender, Masker masker, Environment env) {
            ServiceflowClientInterceptor interceptor =
                    new ServiceflowClientInterceptor(props, serviceName(props, env), sender, masker);
            return builder -> builder.requestInterceptor(interceptor);
        }
    }
}
