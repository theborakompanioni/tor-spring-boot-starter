package org.tbk.tor.spring.config;

import com.google.common.base.CharMatcher;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

import java.net.InetAddress;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static java.util.Objects.requireNonNullElse;


@ConfigurationProperties(
        prefix = "org.tbk.tor",
        ignoreUnknownFields = false
)
@Getter
@AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
public class TorAutoConfigProperties implements Validator {
    private static final boolean DEFAULT_AUTO_PUBLISH_ENABLED = true;
    private static final String DEFAULT_WORKING_DIRECTORY = "tor-working-dir";
    private static final int DEFAULT_VIRTUAL_PORT = 80; // http: 80; https: 443
    // a first start downloads the network directory, which can take longer than a minute on slow or busy hosts
    private static final Duration DEFAULT_START_TIMEOUT = Duration.ofSeconds(120);
    private static final OnionLocationHeaderProperties DEFAULT_ONION_LOCATION_HEADER = new OnionLocationHeaderProperties(true, false);

    private static final HealthCheckProperties DEFAULT_HEALTH_CHECK = new HealthCheckProperties(null, null);

    private static final Mode DEFAULT_MODE = Mode.EMBEDDED;

    private static final ExternalProperties DEFAULT_EXTERNAL = new ExternalProperties(null, null);

    private static final EmbeddedProperties DEFAULT_EMBEDDED = new EmbeddedProperties(null, null);

    /**
     * How Tor is provided to the application.
     */
    public enum Mode {
        /**
         * Tor runs as a child process of the application.
         */
        EMBEDDED,
        /**
         * Tor is managed outside the application (e.g. a system service or a sidecar container).
         */
        EXTERNAL
    }

    private boolean enabled;

    private String workingDirectory;

    private Boolean autoPublishEnabled = DEFAULT_AUTO_PUBLISH_ENABLED;

    private Integer virtualPort;

    @DurationUnit(ChronoUnit.SECONDS)
    private Duration startupTimeout;

    private OnionLocationHeaderProperties onionLocationHeader;

    private HealthCheckProperties health;

    private Mode mode;

    private ExternalProperties external;

    private EmbeddedProperties embedded;

    public String getWorkingDirectory() {
        return requireNonNullElse(workingDirectory, DEFAULT_WORKING_DIRECTORY);
    }

    public boolean getAutoPublishEnabled() {
        return requireNonNullElse(autoPublishEnabled, DEFAULT_AUTO_PUBLISH_ENABLED);
    }

    public int getVirtualPort() {
        return requireNonNullElse(virtualPort, DEFAULT_VIRTUAL_PORT);
    }

    public Duration getStartupTimeout() {
        return requireNonNullElse(startupTimeout, DEFAULT_START_TIMEOUT);
    }

    public OnionLocationHeaderProperties getOnionLocationHeader() {
        return requireNonNullElse(onionLocationHeader, DEFAULT_ONION_LOCATION_HEADER);
    }

    public HealthCheckProperties getHealth() {
        return requireNonNullElse(health, DEFAULT_HEALTH_CHECK);
    }

    public Mode getMode() {
        return requireNonNullElse(mode, DEFAULT_MODE);
    }

    public ExternalProperties getExternal() {
        return requireNonNullElse(external, DEFAULT_EXTERNAL);
    }

    public EmbeddedProperties getEmbedded() {
        return requireNonNullElse(embedded, DEFAULT_EMBEDDED);
    }

    @Override
    public boolean supports(Class<?> clazz) {
        return clazz == TorAutoConfigProperties.class;
    }

    @Override
    public void validate(Object target, Errors errors) {
        TorAutoConfigProperties properties = (TorAutoConfigProperties) target;

        rejectIfBlankOrContainsWhitespaces(errors, "workingDirectory", properties.getWorkingDirectory());
        rejectIfNotGreaterThanZero(errors, "virtualPort", properties.getVirtualPort());

        if (properties.getMode() == Mode.EXTERNAL) {
            errors.pushNestedPath("external");
            ExternalProperties external = properties.getExternal();
            rejectIfBlankOrContainsWhitespaces(errors, "socksHost", external.getSocksHost());
            rejectIfNotGreaterThanZero(errors, "socksPort", external.getSocksPort());
            errors.popNestedPath();
        }
    }

    /**
     * Connection to a Tor instance that is managed outside the application.
     * Only used in mode {@link Mode#EXTERNAL}.
     */
    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class ExternalProperties {
        private static final String DEFAULT_SOCKS_HOST = "127.0.0.1";
        private static final int DEFAULT_SOCKS_PORT = 9050;

        private String socksHost;

        private Integer socksPort;

        public String getSocksHost() {
            return requireNonNullElse(socksHost, DEFAULT_SOCKS_HOST);
        }

        public int getSocksPort() {
            return requireNonNullElse(socksPort, DEFAULT_SOCKS_PORT);
        }
    }

    /**
     * Settings of the Tor that runs as a child process of the application.
     * Only used in mode {@link Mode#EMBEDDED}.
     */
    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class EmbeddedProperties {
        private static final boolean DEFAULT_RESTART_ON_STALL = true;
        // the same as the default of the embedded module, which is optional: do not reference its classes here
        private static final Duration DEFAULT_STALL_TIMEOUT = Duration.ofSeconds(60);

        /**
         * Whether Tor is restarted if its bootstrap makes no progress.
         */
        private Boolean restartOnStall;

        /**
         * How long Tor's bootstrap may make no progress before Tor is restarted. Must be greater than zero.
         */
        @DurationUnit(ChronoUnit.SECONDS)
        private Duration stallTimeout;

        public boolean getRestartOnStall() {
            return requireNonNullElse(restartOnStall, DEFAULT_RESTART_ON_STALL);
        }

        public Duration getStallTimeout() {
            return requireNonNullElse(stallTimeout, DEFAULT_STALL_TIMEOUT);
        }
    }

    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class OnionLocationHeaderProperties {
        private boolean enabled;
        private boolean allowOnLocalhostHttp;
    }

    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class HealthCheckProperties {
        private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

        @DurationUnit(ChronoUnit.SECONDS)
        private Duration timeout;

        private String path;

        public Duration getTimeout() {
            return requireNonNullElse(timeout, DEFAULT_TIMEOUT);
        }

        public Optional<String> getPath() {
            return Optional.ofNullable(path);
        }
    }

    /**
     * According to this specification an entry to torrc is written.
     * e.g.
     * <code>
     * HiddenServiceDir /var/lib/tor/my_website/
     * HiddenServicePort 80 127.0.0.1:8080
     * </code>
     */
    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class HiddenServiceProperties implements Validator {
        private static final int DEFAULT_VIRTUAL_PORT = 80;
        private static final String DEFAULT_HOST = InetAddress.getLoopbackAddress().getHostAddress();

        private String directory;
        private Integer virtualPort;
        private String host;
        private int port;

        public String getHost() {
            return requireNonNullElse(host, DEFAULT_HOST);
        }

        public int getVirtualPort() {
            return requireNonNullElse(virtualPort, DEFAULT_VIRTUAL_PORT);
        }

        @Override
        public boolean supports(Class<?> clazz) {
            return clazz == HiddenServiceProperties.class;
        }

        @Override
        public void validate(Object target, Errors errors) {
            HiddenServiceProperties properties = (HiddenServiceProperties) target;

            rejectIfBlankOrContainsWhitespaces(errors, "directory", properties.getDirectory());
            rejectIfBlankOrContainsWhitespaces(errors, "host", properties.getHost());
            rejectIfNotGreaterThanZero(errors, "port", properties.getPort());
            rejectIfNotGreaterThanZero(errors, "virtualPort", properties.getVirtualPort());
        }
    }

    private static void rejectIfBlankOrContainsWhitespaces(Errors errors, String field, String value) {
        if (value == null || value.isBlank()) {
            errors.rejectValue(field, field + ".invalid", "'" + field + "' must not be empty");
        } else if (CharMatcher.whitespace().matchesAnyOf(value)) {
            errors.rejectValue(field, field + ".unsupported", "'" + field + "' must not contain whitespaces - unsupported value");
        }
    }

    private static void rejectIfNotGreaterThanZero(Errors errors, String field, int value) {
        if (value <= 0) {
            errors.rejectValue(field, field + ".invalid", "'" + field + "' must be greater than zero");
        }
    }
}
