package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Primary;
import org.tbk.tor.OnionServiceDefinition;

import java.io.File;

import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

@Slf4j
@AutoConfiguration(before = TorAutoConfiguration.class)
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
@ConditionalOnWebApplication
@ConditionalOnClass(WebServerApplicationContext.class)
// spring boot only registers them with its web server auto-configuration, which an application may exclude
@EnableConfigurationProperties(ServerProperties.class)
public class TorOnionServiceAutoConfiguration {

    private final TorAutoConfigProperties properties;

    public TorOnionServiceAutoConfiguration(TorAutoConfigProperties properties) {
        this.properties = requireNonNull(properties);
    }

    /**
     * Publishes the application itself, see {@link OnPublishableWebServerCondition}.
     */
    @Primary
    @Bean("applicationOnionServiceDefinition")
    @ConditionalOnBooleanProperty(value = "org.tbk.tor.auto-publish-enabled", matchIfMissing = true)
    // only an embedded tor can publish the application as onion service
    @Conditional({OnModeCondition.Embedded.class, OnPublishableWebServerCondition.class})
    @SuppressFBWarnings("PATH_TRAVERSAL_IN")
    public OnionServiceDefinition applicationOnionServiceDefinition(ServerProperties serverProperties) {
        int port = requireNonNullElse(serverProperties.getPort(), OnPublishableWebServerCondition.DEFAULT_SERVER_PORT);

        log.info("The application (port {}) will be published as onion service. "
                + "To opt out, set 'org.tbk.tor.auto-publish-enabled=false'.", port);

        return OnionServiceDefinition.builder()
                .directory(new File(properties.workingDirectory(), "spring_boot_app"))
                .virtualPort(properties.virtualPort())
                .port(port)
                .host(OnPublishableWebServerCondition.TOR_TARGET_HOST)
                .build();
    }
}
