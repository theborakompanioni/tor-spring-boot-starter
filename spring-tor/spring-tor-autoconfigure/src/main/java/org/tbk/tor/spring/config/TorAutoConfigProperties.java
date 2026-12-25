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
    private static final Duration DEFAULT_START_TIMEOUT = Duration.ofSeconds(60);
    private static final OnionLocationHeaderProperties DEFAULT_ONION_LOCATION_HEADER = new OnionLocationHeaderProperties(true, false);

    private static final HealthCheckProperties DEFAULT_HEALTH_CHECK = new HealthCheckProperties(null, null);

    private boolean enabled;

    private String workingDirectory;

    private Boolean autoPublishEnabled = DEFAULT_AUTO_PUBLISH_ENABLED;

    // currently only one service possible and therefore one virtual port is supported by embedded tor : /
    private Integer virtualPort;

    @DurationUnit(ChronoUnit.SECONDS)
    private Duration startupTimeout;

    private OnionLocationHeaderProperties onionLocationHeader;

    private HealthCheckProperties health;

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

    @Override
    public boolean supports(Class<?> clazz) {
        return clazz == TorAutoConfigProperties.class;
    }

    @Override
    public void validate(Object target, Errors errors) {
        TorAutoConfigProperties properties = (TorAutoConfigProperties) target;

        rejectIfBlankOrContainsWhitespaces(errors, "workingDirectory", properties.getWorkingDirectory());
        rejectIfNotGreaterThanZero(errors, "virtualPort", properties.getVirtualPort());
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
        // private List<Integer> virtualPorts; <-- multiple values not yet supported by netlayer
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

    // TODO: currently unused till netlayer can include multiple socket definitions
    // see https://github.com/bisq-network/netlayer/pull/13 for more information
    @Getter
    @AllArgsConstructor(onConstructor = @__(@ConstructorBinding))
    public static class HiddenServiceSocketProperties implements Validator {
        private String directory;
        private int port;
        private Integer virtualPort; // the "port" of the onion address

        @DurationUnit(ChronoUnit.SECONDS)
        private Duration startupTimeout;

        public int getVirtualPort() {
            return requireNonNullElse(virtualPort, port);
        }

        public Duration getStartupTimeout() {
            return requireNonNullElse(startupTimeout, DEFAULT_START_TIMEOUT);
        }

        @Override
        public boolean supports(Class<?> clazz) {
            return clazz == HiddenServiceSocketProperties.class;
        }

        @Override
        public void validate(Object target, Errors errors) {
            HiddenServiceSocketProperties properties = (HiddenServiceSocketProperties) target;

            rejectIfBlankOrContainsWhitespaces(errors, "directory", properties.getDirectory());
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
