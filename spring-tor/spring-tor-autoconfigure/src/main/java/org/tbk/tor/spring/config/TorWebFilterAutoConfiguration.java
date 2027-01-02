package org.tbk.tor.spring.config;

import jakarta.servlet.Filter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.spring.filter.OnionLocationHeaderFilter;
import org.tbk.tor.spring.filter.OnionLocationHeaderWebFilter;

import java.util.Optional;

@AutoConfiguration(after = TorOnionServiceAutoConfiguration.class)
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
@ConditionalOnWebApplication
public class TorWebFilterAutoConfiguration {

    // nested, as the servlet api is usually missing in reactive applications, and reactor in servlet applications

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = Type.SERVLET)
    @ConditionalOnClass(Filter.class)
    static class ServletConfiguration {

        @Bean
        @ConditionalOnBean(OnionServiceDefinition.class)
        @ConditionalOnBooleanProperty(value = "org.tbk.tor.onion-location-header.enabled", matchIfMissing = true)
        FilterRegistrationBean<OnionLocationHeaderFilter> onionLocationHeaderFilter(ObjectProvider<OnionServiceDefinition> onionServiceDefinition,
                                                                                    TorAutoConfigProperties properties) {
            OnionLocationHeaderFilter filter = Optional.ofNullable(onionServiceDefinition.getIfUnique())
                    .map(OnionLocationHeaderFilter::create)
                    .orElseGet(OnionLocationHeaderFilter::noop);

            filter.setAllowOnLocalhostWithHttp(properties.onionLocationHeader().allowOnLocalhostHttp());

            var bean = new FilterRegistrationBean<OnionLocationHeaderFilter>();
            bean.setFilter(filter);
            bean.setOrder(Ordered.LOWEST_PRECEDENCE);
            return bean;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = Type.REACTIVE)
    static class ReactiveConfiguration {

        @Bean
        @Order(Ordered.LOWEST_PRECEDENCE)
        @ConditionalOnBean(OnionServiceDefinition.class)
        @ConditionalOnBooleanProperty(value = "org.tbk.tor.onion-location-header.enabled", matchIfMissing = true)
        OnionLocationHeaderWebFilter onionLocationHeaderWebFilter(ObjectProvider<OnionServiceDefinition> onionServiceDefinition,
                                                                  TorAutoConfigProperties properties) {
            OnionLocationHeaderWebFilter filter = Optional.ofNullable(onionServiceDefinition.getIfUnique())
                    .map(OnionLocationHeaderWebFilter::create)
                    .orElseGet(OnionLocationHeaderWebFilter::noop);

            filter.setAllowOnLocalhostWithHttp(properties.onionLocationHeader().allowOnLocalhostHttp());
            return filter;
        }
    }

}
