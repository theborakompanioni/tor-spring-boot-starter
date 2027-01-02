package org.tbk.tor.spring.config;

import com.google.common.collect.ImmutableMap;
import org.apache.http.impl.client.CloseableHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.autoconfigure.info.ConditionalOnEnabledInfoContributor;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.health.autoconfigure.contributor.CompositeHealthContributorConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.spring.actuate.health.OnionServiceHealthIndicator;
import org.tbk.tor.spring.actuate.health.OnionServicePublicationStatus;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@AutoConfiguration(after = {
        TorOnionServiceAutoConfiguration.class,
        TorAutoConfiguration.class,
        TorHttpClientAutoConfiguration.class
})
@ConditionalOnProperty(value = "org.tbk.tor.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnClass({
        HealthContributor.class,
        OnionServiceDefinition.class
})
public class TorHealthContributorAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(OnionServiceDefinition.class)
    @ConditionalOnEnabledHealthIndicator("onionService")
    // cannot be an inner static class - would not be picked up by spring correctly
    public class TorOnionServiceHealthContributorAutoConfiguration extends
            CompositeHealthContributorConfiguration<OnionServiceHealthIndicator, OnionServiceDefinition> {

        public TorOnionServiceHealthContributorAutoConfiguration(
                TorAutoConfigProperties properties,
                @Qualifier("torHttpClient") CloseableHttpClient torHttpClient,
                ObjectProvider<OnionServicePublicationStatus> publicationStatus) {
            super(bean -> new OnionServiceHealthIndicator(properties.getHealth(), bean, torHttpClient,
                    publicationStatus.getIfAvailable(() -> OnionServicePublicationStatus.ASSUME_PUBLISHED)));
        }

        @Bean
        @ConditionalOnMissingBean(name = {"onionServiceHealthIndicator", "onionServiceHealthContributor"})
        public HealthContributor onionServiceHealthContributor(Map<String, OnionServiceDefinition> onionServices) {
            // not empty: this configuration is only active if there are onion services
            return createContributor(onionServices);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(EmbeddedTorClient.class)
    static class EmbeddedTorPublicationStatusConfiguration {

        // an embedded tor tells when it has published its onion services
        @Bean
        @ConditionalOnBean(EmbeddedTorClient.class)
        @ConditionalOnMissingBean(OnionServicePublicationStatus.class)
        public OnionServicePublicationStatus onionServicePublicationStatus(EmbeddedTorClient torClient) {
            return torClient::isPublished;
        }
    }

    @Bean
    @ConditionalOnSingleCandidate(TorClient.class)
    @ConditionalOnEnabledInfoContributor("tor")
    @ConditionalOnMissingBean(name = "torInfoContributor")
    public InfoContributor torInfoContributor(TorClient torClient) {
        return builder -> {
            ImmutableMap.Builder<String, Object> detailBuilder = ImmutableMap.builder();

            try {
                InetSocketAddress socksAddress = torClient.getSocksAddress();
                detailBuilder.put("proxy_available", true)
                        .put("proxy_port", socksAddress.getPort())
                        // the host string: the address is null if the host of an external tor is not resolved yet
                        .put("proxy_address", socksAddress.getHostString());
            } catch (IllegalStateException _) {
                detailBuilder.put("proxy_available", false);
            }

            builder.withDetail("tor", detailBuilder.build());
        };
    }

    @Bean
    @ConditionalOnBean(OnionServiceDefinition.class)
    @ConditionalOnEnabledInfoContributor("tor")
    @ConditionalOnMissingBean(name = "onionServiceInfoContributor")
    public InfoContributor onionServiceInfoContributor(List<OnionServiceDefinition> onionServices) {
        return builder -> {
            Map<String, Object> onionServiceInfos = onionServices.stream()
                    .collect(Collectors.toMap(OnionServiceDefinition::getName, val -> {
                        return ImmutableMap.<String, Object>builder()
                                .put("name", val.getName())
                                .put("virtual_host", val.getOnionAddress().orElse("unknown"))
                                .put("virtual_port", val.getVirtualPort())
                                .put("host", val.getHost())
                                .put("port", val.getPort())
                                .build();
                    }));

            builder.withDetails(ImmutableMap.<String, Object>builder()
                    .put("onionService", onionServiceInfos)
                    .build());
        };
    }
}

