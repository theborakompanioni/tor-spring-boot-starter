package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.BootstrapStallPolicy;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;
import org.tbk.tor.spring.config.TorAutoConfigProperties.ExternalProperties;

import java.io.File;
import java.net.InetSocketAddress;

import static java.util.Objects.requireNonNull;
import static org.tbk.tor.spring.config.TorAutoConfigProperties.requirePositive;

@AutoConfiguration
@EnableConfigurationProperties(TorAutoConfigProperties.class)
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
public class TorAutoConfiguration {

    private final TorAutoConfigProperties properties;

    public TorAutoConfiguration(TorAutoConfigProperties properties) {
        this.properties = requireNonNull(properties);
    }

    /**
     * Starts Tor as a child process. All {@link OnionServiceDefinition} beans are published as onion services.
     *
     * <p>A nested configuration, so that the bean can have the type {@link EmbeddedTorClient}, which can be injected,
     * and the class is only loaded if the optional embedded module is present.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(EmbeddedTorClient.class)
    @Conditional(OnModeCondition.Embedded.class)
    static class EmbeddedTorClientConfiguration {

        /**
         * Decides when a Tor that does not become ready is restarted. Define a bean of this type to decide otherwise.
         *
         * <p>Lazy: the settings are only checked if the policy is used, i.e. not with a user-defined tor client.
         */
        @Lazy
        @Bean(name = "torBootstrapStallPolicy")
        @ConditionalOnMissingBean(BootstrapStallPolicy.class)
        BootstrapStallPolicy torBootstrapStallPolicy(TorAutoConfigProperties properties) {
            return BootstrapStallPolicy.restartAfterNoProgress(requirePositive("stall-timeout", properties.stallTimeout()));
        }

        // with spring.main.lazy-initialization, nothing may ask for the client: the application would not be published
        @Lazy(false)
        @Bean(name = "torClient", destroyMethod = "close")
        @ConditionalOnMissingBean(TorClient.class)
        @SuppressFBWarnings("PATH_TRAVERSAL_IN")
        EmbeddedTorClient embeddedTorClient(TorAutoConfigProperties properties,
                                            ObjectProvider<OnionServiceDefinition> onionServices,
                                            BootstrapStallPolicy stallPolicy) {
            return EmbeddedTorClient.start(
                    new File(properties.workingDirectory()),
                    onionServices.orderedStream().toList(),
                    requirePositive("startup-timeout", properties.startupTimeout()),
                    stallPolicy
            );
        }

        /**
         * Tells health, info and metrics whether the embedded Tor has published the onion services.
         */
        @Bean
        // declared after the client: the condition only sees beans that have been declared before
        @ConditionalOnBean(EmbeddedTorClient.class)
        @ConditionalOnMissingBean(OnionServicePublicationStatus.class)
        OnionServicePublicationStatus onionServicePublicationStatus(EmbeddedTorClient torClient) {
            return torClient::isPublished;
        }
    }

    /**
     * Connects to a Tor instance that is managed outside the application.
     */
    @Bean(name = "torClient")
    @ConditionalOnMissingBean(TorClient.class)
    @Conditional(OnModeCondition.External.class)
    public TorClient externalTorClient() {
        ExternalProperties external = properties.external();
        return new ExternalTorClient(new InetSocketAddress(external.socksHost(), external.socksPort()));
    }
}
