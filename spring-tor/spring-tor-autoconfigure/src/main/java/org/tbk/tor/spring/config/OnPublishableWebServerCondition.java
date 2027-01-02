package org.tbk.tor.spring.config;

import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.server.Ssl;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.ConfigurationCondition;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.web.context.WebApplicationContext;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;

import java.net.InetAddress;

import static java.util.Objects.requireNonNullElse;

/**
 * Matches if the embedded Tor can forward onion service traffic to the web server of the application.
 * Logs why if it cannot, unless the user defines onion services.
 */
@Slf4j
class OnPublishableWebServerCondition extends SpringBootCondition implements ConfigurationCondition {
    static final int DEFAULT_SERVER_PORT = 8080; // the default of spring boot, which has no constant for it
    static final String TOR_TARGET_HOST = "127.0.0.1";

    @Override
    public ConfigurationPhase getConfigurationPhase() {
        return ConfigurationPhase.REGISTER_BEAN;
    }

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        if (hasBean(context, OnionServiceDefinition.class)) {
            return ConditionOutcome.noMatch(message("an OnionServiceDefinition bean is defined by the user"));
        }
        if (hasBean(context, TorClient.class)) {
            return notPublished(Level.INFO, "a TorClient bean is defined by the user, which the starter does not configure",
                    "If this Tor publishes the application, define an OnionServiceDefinition bean for it");
        }
        if (!runsEmbeddedWebServer(context)) {
            return notPublished(Level.INFO, "it runs no embedded web server (e.g. a test with a mock web environment, a war deployment)",
                    "If another web server serves it, define an OnionServiceDefinition bean for its port");
        }

        Binder binder = Binder.get(context.getEnvironment());

        int port = requireNonNullElse(binder.bind("server.port", Integer.class).orElse(null), DEFAULT_SERVER_PORT);
        if (port <= 0) {
            return notPublished(Level.INFO, "it has no fixed port: 'server.port' is " + port,
                    "Set 'server.port' to a fixed port");
        }
        if (Ssl.isEnabled(binder.bind("server.ssl", Ssl.class).orElse(null))) {
            return notPublished(Level.WARN, "its web server uses TLS ('server.ssl'), but onion services forward plain HTTP",
                    "Add a plain HTTP connector on " + TOR_TARGET_HOST + " and define an OnionServiceDefinition bean for its port");
        }
        InetAddress address = binder.bind("server.address", InetAddress.class).orElse(null);
        if (address != null && !address.isAnyLocalAddress() && !TOR_TARGET_HOST.equals(address.getHostAddress())) {
            return notPublished(Level.WARN, "its web server listens on " + address.getHostAddress()
                            + " ('server.address'), but Tor forwards to " + TOR_TARGET_HOST,
                    "Remove 'server.address' or set it to " + TOR_TARGET_HOST);
        }
        return ConditionOutcome.match(message("the web server is reachable at " + TOR_TARGET_HOST));
    }

    private static boolean hasBean(ConditionContext context, Class<?> type) {
        // no eager init: beans must not be created while conditions are evaluated
        return BeanFactoryUtils.beanNamesForTypeIncludingAncestors(context.getBeanFactory(), type, true, false).length > 0;
    }

    private static boolean runsEmbeddedWebServer(ConditionContext context) {
        return context.getResourceLoader() instanceof WebServerApplicationContext applicationContext
                // a servlet context before the web server has been created is the one of a container (war deployment)
                && !(applicationContext instanceof WebApplicationContext servletApplication && servletApplication.getServletContext() != null);
    }

    private static ConditionOutcome notPublished(Level level, String reason, String hint) {
        log.atLevel(level).log("The application is not published as onion service: {}. "
                + "{}, or silence this message with 'org.tbk.tor.auto-publish-enabled=false'.", reason, hint);
        return ConditionOutcome.noMatch(message(reason));
    }

    private static ConditionMessage message(String reason) {
        return ConditionMessage.forCondition("Publishable Web Server").because(reason);
    }
}
