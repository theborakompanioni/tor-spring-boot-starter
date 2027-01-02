package org.tbk.tor.spring.config;

import com.google.common.base.CharMatcher;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DataObjectPropertyName;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

import javax.annotation.Nullable;
import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * Settings of the starter. The descriptions and default values are part of the published configuration metadata.
 *
 * <p>Numbers and booleans are boxed: an empty environment variable is bound to the default value instead of failing the start.
 *
 * @param enabled             Whether to enable Tor for the application.
 * @param mode                Whether Tor runs as a child process of the application (embedded) or is managed outside of it (external).
 * @param workingDirectory    Directory of the embedded Tor, which contains the keys of the onion services.
 * @param startupTimeout      How long the embedded Tor may take to become ready before the application fails to start.
 *                            Must be greater than zero. If no unit is given, seconds are used.
 * @param stallTimeout        How long the start of the embedded Tor may make no progress before Tor is restarted.
 *                            Must be greater than zero. If no unit is given, seconds are used.
 * @param autoPublishEnabled  Whether to publish the web server of the application as onion service.
 * @param virtualPort         Port at which the onion service of the application is reachable.
 * @param external            Connection to a Tor instance that is managed outside the application.
 * @param health              Health check of the onion services.
 * @param onionLocationHeader Response header that tells visitors about the onion service.
 */
@ConfigurationProperties(
        prefix = TorAutoConfigProperties.PREFIX,
        ignoreUnknownFields = false
)
public record TorAutoConfigProperties(
        @DefaultValue("true") Boolean enabled,
        @DefaultValue("embedded") Mode mode,
        @DefaultValue("tor-working-dir") String workingDirectory,
        // a first start downloads the network directory, which can take longer than a minute on slow or busy hosts
        @DefaultValue("120s") @DurationUnit(ChronoUnit.SECONDS) Duration startupTimeout,
        // the same as the default of the embedded module, which is optional: do not reference its classes here
        @DefaultValue("20s") @DurationUnit(ChronoUnit.SECONDS) Duration stallTimeout,
        @DefaultValue("true") Boolean autoPublishEnabled,
        @DefaultValue("80") Integer virtualPort,
        @DefaultValue ExternalProperties external,
        @DefaultValue HealthCheckProperties health,
        @DefaultValue OnionLocationHeaderProperties onionLocationHeader
) implements Validator {
    static final String PREFIX = "org.tbk.tor";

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

    /**
     * Connection to a Tor instance that is managed outside the application.
     * Only used in mode {@link Mode#EXTERNAL}.
     *
     * @param socksHost Host of the SOCKS proxy of the external Tor.
     * @param socksPort Port of the SOCKS proxy of the external Tor.
     */
    public record ExternalProperties(
            @DefaultValue("127.0.0.1") String socksHost,
            @DefaultValue("9050") Integer socksPort
    ) {
    }

    /**
     * Health check of the onion services.
     *
     * @param timeout How long the request to the path may take to connect, and then to be answered. Only used if a path
     *                is set. If no unit is given, seconds are used.
     * @param path    Path to request from the onion services through Tor, e.g. "/". They are only requested if it is set.
     */
    public record HealthCheckProperties(
            @DefaultValue("30s") @DurationUnit(ChronoUnit.SECONDS) Duration timeout,
            @Nullable String path
    ) {
    }

    /**
     * Response header that tells visitors about the onion service.
     *
     * @param enabled              Whether to add the Onion-Location header to HTTPS responses.
     * @param allowOnLocalhostHttp Whether to add the header to HTTP responses on localhost, too, e.g. during development.
     */
    public record OnionLocationHeaderProperties(
            @DefaultValue("true") Boolean enabled,
            @DefaultValue("false") Boolean allowOnLocalhostHttp
    ) {
    }

    @Override
    public boolean supports(Class<?> clazz) {
        return clazz == TorAutoConfigProperties.class;
    }

    @Override
    public void validate(Object target, Errors errors) {
        TorAutoConfigProperties properties = (TorAutoConfigProperties) target;

        rejectIfBlank(errors, "workingDirectory", properties.workingDirectory());
        rejectIfNotAPort(errors, "virtualPort", properties.virtualPort());

        if (properties.mode() == Mode.EXTERNAL) {
            errors.pushNestedPath("external");
            rejectIfBlankOrContainsWhitespaces(errors, "socksHost", properties.external().socksHost());
            rejectIfNotAPort(errors, "socksPort", properties.external().socksPort());
            errors.popNestedPath();
        }
    }

    /**
     * Checks a timeout where it is used: an invalid one does not matter if e.g. the user replaces the bean that needs it.
     *
     * @param property name of the property without prefix, e.g. {@code startup-timeout}
     */
    static Duration requirePositive(String property, Duration timeout) {
        if (!timeout.isPositive()) {
            throw new IllegalArgumentException("'" + PREFIX + "." + property + "' must be greater than zero: " + timeout);
        }
        return timeout;
    }

    private static void rejectIfBlank(Errors errors, String field, String value) {
        if (value.isBlank()) {
            errors.rejectValue(field, field + ".invalid", quotedName(errors, field) + " must not be empty");
        }
    }

    private static void rejectIfBlankOrContainsWhitespaces(Errors errors, String field, String value) {
        rejectIfBlank(errors, field, value);
        if (!value.isBlank() && CharMatcher.whitespace().matchesAnyOf(value)) {
            errors.rejectValue(field, field + ".unsupported", quotedName(errors, field) + " must not contain whitespaces");
        }
    }

    private static void rejectIfNotAPort(Errors errors, String field, int value) {
        if (value < 1 || value > 65535) {
            errors.rejectValue(field, field + ".invalid", quotedName(errors, field) + " must be between 1 and 65535");
        }
    }

    /**
     * The complete name of a property as users write it, e.g. {@code 'org.tbk.tor.virtual-port'}.
     */
    private static String quotedName(Errors errors, String field) {
        return "'" + PREFIX + "." + DataObjectPropertyName.toDashedForm(errors.getNestedPath() + field) + "'";
    }
}
