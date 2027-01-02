package org.tbk.tor.spring.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.autoconfigure.info.ConditionalOnEnabledInfoContributor;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.CompositeHealthContributor;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.ClassUtils;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;
import org.tbk.tor.spring.actuate.health.OnionServiceHealthIndicator;
import org.tbk.tor.spring.actuate.health.TorHealthIndicator;
import org.tbk.tor.spring.actuate.info.TorInfoContributor;

import java.util.Map;
import java.util.function.Function;

/**
 * Tells in the health and info endpoints whether Tor works and what it publishes.
 */
@AutoConfiguration(after = {
        TorOnionServiceAutoConfiguration.class,
        TorAutoConfiguration.class
})
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
@ConditionalOnClass(HealthContributor.class)
public class TorHealthContributorAutoConfiguration {

    // the embedded module is optional
    private static final boolean EMBEDDED_MODULE_PRESENT = ClassUtils.isPresent(
            "org.tbk.tor.embedded.EmbeddedTorClient", TorHealthContributorAutoConfiguration.class.getClassLoader());

    @Bean
    @ConditionalOnSingleCandidate(TorClient.class)
    @ConditionalOnEnabledHealthIndicator("tor")
    @ConditionalOnMissingBean(name = {"torHealthIndicator", "torHealthContributor"})
    public HealthContributor torHealthContributor(TorClient torClient) {
        return new TorHealthIndicator(torClient, mode(torClient));
    }

    @Bean
    @ConditionalOnBean(OnionServiceDefinition.class)
    // kebab-case: only this spelling lets users write the property in any other one
    @ConditionalOnEnabledHealthIndicator("onion-service")
    @ConditionalOnMissingBean(name = {"onionServiceHealthIndicator", "onionServiceHealthContributor"})
    public HealthContributor onionServiceHealthContributor(Map<String, OnionServiceDefinition> onionServices,
                                                           ObjectProvider<OnionServicePublicationStatus> publicationStatus) {
        Function<OnionServiceDefinition, HealthContributor> indicator =
                it -> new OnionServiceHealthIndicator(it, publicationStatus.getIfAvailable());

        return onionServices.size() == 1
                ? indicator.apply(onionServices.values().iterator().next())
                : CompositeHealthContributor.fromMap(onionServices, indicator);
    }

    // nested: spring boot has a module for health without info
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(InfoContributor.class)
    static class InfoContributorConfiguration {

        @Bean
        @ConditionalOnSingleCandidate(TorClient.class)
        @ConditionalOnEnabledInfoContributor("tor")
        @ConditionalOnMissingBean(name = "torInfoContributor")
        InfoContributor torInfoContributor(TorClient torClient,
                                           ObjectProvider<OnionServiceDefinition> onionServices,
                                           ObjectProvider<OnionServicePublicationStatus> publicationStatus) {
            return new TorInfoContributor(torClient, mode(torClient),
                    onionServices.orderedStream().toList(), publicationStatus.getIfAvailable());
        }
    }

    /**
     * Tells by the client how Tor is provided: the configured mode is irrelevant if the client is user-defined.
     */
    private static String mode(TorClient torClient) {
        if (torClient instanceof ExternalTorClient) {
            return "external";
        }
        return EMBEDDED_MODULE_PRESENT && torClient instanceof EmbeddedTorClient ? "embedded" : "custom";
    }
}
