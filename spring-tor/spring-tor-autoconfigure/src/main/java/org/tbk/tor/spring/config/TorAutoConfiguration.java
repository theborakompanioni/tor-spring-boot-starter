package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
import org.tbk.tor.spring.config.TorAutoConfigProperties.EmbeddedProperties;
import org.tbk.tor.spring.config.TorAutoConfigProperties.ExternalProperties;

import java.io.File;
import java.net.InetSocketAddress;
import java.time.Duration;

import static java.util.Objects.requireNonNull;

@AutoConfiguration
@EnableConfigurationProperties(TorAutoConfigProperties.class)
@ConditionalOnProperty(value = "org.tbk.tor.enabled", havingValue = "true", matchIfMissing = true)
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
            EmbeddedProperties embedded = properties.embedded();
            if (!embedded.restartOnStall()) {
                return BootstrapStallPolicy.neverRestart();
            }
            Duration stallTimeout = embedded.stallTimeout();
            if (stallTimeout.isZero() || stallTimeout.isNegative()) {
                throw new IllegalArgumentException(
                        "'org.tbk.tor.embedded.stall-timeout' must be greater than zero: " + stallTimeout);
            }
            return BootstrapStallPolicy.restartAfterNoProgress(stallTimeout);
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
                    properties.startupTimeout(),
                    stallPolicy
            );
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
