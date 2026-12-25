package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Primary;
import org.tbk.tor.hs.HiddenServiceDefinition;

import java.io.File;
import java.net.InetAddress;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Slf4j
@AutoConfiguration(before = TorAutoConfiguration.class)
@ConditionalOnProperty(value = "org.tbk.tor.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnWebApplication
public class TorHiddenServiceAutoConfiguration {

    private final TorAutoConfigProperties properties;

    public TorHiddenServiceAutoConfiguration(TorAutoConfigProperties properties) {
        this.properties = requireNonNull(properties);
    }

    @Primary
    @Bean("applicationHiddenServiceDefinition")
    @ConditionalOnMissingBean(name = "applicationHiddenServiceDefinition")
    @ConditionalOnBean(ServerProperties.class)
    @Conditional(OnAutoPublishEnabledAndServerPortSpecified.class)
    @SuppressFBWarnings("PATH_TRAVERSAL_IN")
    public HiddenServiceDefinition applicationHiddenServiceDefinition(ServerProperties serverProperties) {
        Integer port = serverProperties.getPort();
        if (port == null) {
            throw new IllegalStateException("Cannot publish hidden service for application. "
                    + "Please specify 'server.port' or disable auto publishing with 'org.tbk.tor.auto-publish-enabled=false'");
        }

        String hiddenServiceDir = String.format("%s/%s", properties.getWorkingDirectory(), "spring_boot_app");

        return HiddenServiceDefinition.builder()
                .directory(new File(hiddenServiceDir))
                .virtualPort(properties.getVirtualPort())
                .port(port)
                .host(Optional.ofNullable(serverProperties.getAddress())
                        .map(InetAddress::getHostAddress)
                        .orElseGet(() -> InetAddress.getLoopbackAddress().getHostAddress()))
                .build();
    }

    static class OnAutoPublishEnabledAndServerPortSpecified extends AllNestedConditions {

        OnAutoPublishEnabledAndServerPortSpecified() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(name = "org.tbk.tor.auto-publish-enabled", havingValue = "true", matchIfMissing = true)
        static class OnAutoPublishEnabled {
        }

        @ConditionalOnProperty(name = "server.port")
        static class OnServerPortSpecified {
        }

        @ConditionalOnProperty(name = "org.tbk.tor.mode", havingValue = "embedded", matchIfMissing = true)
        static class OnEmbeddedMode {
            // only an embedded tor can publish the application as hidden service
        }

        @ConditionalOnMissingBean(HiddenServiceDefinition.class)
        static class OnMissingBean {
            // do not publish the application if hidden services are defined by the user
        }
    }
}
