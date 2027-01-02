package org.tbk.tor.spring.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.annotation.Bean;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;
import org.tbk.tor.spring.actuate.SocksProxyStatus;

import java.util.List;

/**
 * Tells in metrics whether Tor works and which onion services are published.
 */
@AutoConfiguration(after = {
        TorOnionServiceAutoConfiguration.class,
        TorAutoConfiguration.class
})
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
@ConditionalOnClass(MeterBinder.class)
public class TorMetricsAutoConfiguration {

    @Bean
    @ConditionalOnSingleCandidate(TorClient.class)
    @ConditionalOnMissingBean(name = "torMetrics")
    public MeterBinder torMetrics(TorClient torClient) {
        return registry -> Gauge.builder("tor.available", torClient, it -> SocksProxyStatus.check(it).isAvailable() ? 1 : 0)
                .description("Whether Tor's SOCKS proxy accepts connections")
                .register(registry);
    }

    @Bean
    @ConditionalOnBean({OnionServiceDefinition.class, OnionServicePublicationStatus.class})
    @ConditionalOnMissingBean(name = "onionServiceMetrics")
    public MeterBinder onionServiceMetrics(List<OnionServiceDefinition> onionServices,
                                           OnionServicePublicationStatus publicationStatus) {
        return registry -> onionServices.forEach(onionService -> Gauge
                .builder("tor.onion.service.published", onionService, it -> publicationStatus.isPublished(it) ? 1 : 0)
                .description("Whether the onion service is published")
                .tag("name", onionService.getName())
                .register(registry));
    }
}
