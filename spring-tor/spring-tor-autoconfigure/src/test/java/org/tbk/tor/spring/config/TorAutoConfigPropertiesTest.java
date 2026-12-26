package org.tbk.tor.spring.config;

import com.google.common.base.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;
import org.tbk.tor.embedded.BootstrapStallPolicy;
import org.tbk.tor.spring.config.TorAutoConfigProperties.HiddenServiceProperties;
import org.tbk.tor.spring.config.TorAutoConfigProperties.Mode;

import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorAutoConfigPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TorAutoConfigProperties.class)
    static class PropertiesConfig {
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    private static String causalChainMessages(Throwable throwable) {
        return Throwables.getCausalChain(throwable).stream()
                .map(Throwable::getMessage)
                .toList()
                .toString();
    }

    private static Errors validate(Validator validator, Object target) {
        Errors errors = new BeanPropertyBindingResult(target, "target");
        validator.validate(target, errors);
        return errors;
    }

    @Test
    void itShouldApplyDefaults() {
        this.contextRunner.run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.getWorkingDirectory(), is("tor-working-dir"));
            assertThat(properties.getAutoPublishEnabled(), is(true));
            assertThat(properties.getVirtualPort(), is(80));
            assertThat(properties.getStartupTimeout(), is(Duration.ofSeconds(120)));
            assertThat(properties.getOnionLocationHeader().isEnabled(), is(true));
            assertThat(properties.getOnionLocationHeader().isAllowOnLocalhostHttp(), is(false));
            assertThat(properties.getHealth().getTimeout(), is(Duration.ofSeconds(30)));
            assertThat(properties.getHealth().getPath().isPresent(), is(false));
            assertThat(properties.getMode(), is(Mode.EMBEDDED));
            assertThat(properties.getExternal().getSocksHost(), is("127.0.0.1"));
            assertThat(properties.getExternal().getSocksPort(), is(9050));
            assertThat(properties.getEmbedded().getRestartOnStall(), is(true));
            assertThat("the default of the embedded module",
                    properties.getEmbedded().getStallTimeout(), is(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT));
        });
    }

    @Test
    void itShouldBindEmbeddedSettings() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.embedded.restart-on-stall=false",
                "org.tbk.tor.embedded.stall-timeout=20"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.getEmbedded().getRestartOnStall(), is(false));
            assertThat("a number without unit is seconds", properties.getEmbedded().getStallTimeout(), is(Duration.ofSeconds(20)));
        });
    }

    @Test
    void itShouldBindStallTimeoutWithoutJudgingIt() {
        // it is judged where it is used (see TorAutoConfigurationTest): not at all with a user-defined policy or tor client
        this.contextRunner.withPropertyValues("org.tbk.tor.embedded.stall-timeout=0s").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBean(TorAutoConfigProperties.class).getEmbedded().getStallTimeout(), is(Duration.ZERO));
        });
    }

    @Test
    void itShouldBindExternalMode() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-host=tor",
                "org.tbk.tor.external.socks-port=9150"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.getMode(), is(Mode.EXTERNAL));
            assertThat(properties.getExternal().getSocksHost(), is("tor"));
            assertThat(properties.getExternal().getSocksPort(), is(9150));
        });
    }

    @Test
    void itShouldRejectInvalidExternalSettingsInExternalMode() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-host= ",
                "org.tbk.tor.external.socks-port=0"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            String messages = causalChainMessages(context.getStartupFailure());
            assertThat(messages, containsString("'socksHost' must not be empty"));
            assertThat(messages, containsString("'socksPort' must be greater than zero"));
        });
    }

    @Test
    void itShouldIgnoreExternalSettingsInEmbeddedMode() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.external.socks-port=0"
        ).run(context -> assertThat(context.getStartupFailure(), is(nullValue())));
    }

    @Test
    void itShouldBindValues() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.working-directory=my-tor-dir",
                "org.tbk.tor.auto-publish-enabled=false",
                "org.tbk.tor.virtual-port=443",
                "org.tbk.tor.startup-timeout=5s",
                "org.tbk.tor.health.timeout=7s",
                "org.tbk.tor.health.path=/actuator/health"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.getWorkingDirectory(), is("my-tor-dir"));
            assertThat(properties.getAutoPublishEnabled(), is(false));
            assertThat(properties.getVirtualPort(), is(443));
            assertThat(properties.getStartupTimeout(), is(Duration.ofSeconds(5)));
            assertThat(properties.getHealth().getTimeout(), is(Duration.ofSeconds(7)));
            assertThat(properties.getHealth().getPath().orElseThrow(), is("/actuator/health"));
        });
    }

    @Test
    void itShouldBindDurationsWithoutUnitAsSeconds() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.startup-timeout=5",
                "org.tbk.tor.health.timeout=7"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.getStartupTimeout(), is(Duration.ofSeconds(5)));
            assertThat(properties.getHealth().getTimeout(), is(Duration.ofSeconds(7)));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "   "})
    void itShouldRejectBlankWorkingDirectory(String workingDirectory) {
        this.contextRunner.withPropertyValues("org.tbk.tor.working-directory=" + workingDirectory).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            assertThat(causalChainMessages(context.getStartupFailure()),
                    containsString("'workingDirectory' must not be empty"));
        });
    }

    @Test
    void itShouldRejectWorkingDirectoryWithWhitespaces() {
        this.contextRunner.withPropertyValues("org.tbk.tor.working-directory=my tor dir").run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            assertThat(causalChainMessages(context.getStartupFailure()),
                    containsString("'workingDirectory' must not contain whitespaces - unsupported value"));
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void itShouldRejectNonPositiveVirtualPort(int virtualPort) {
        this.contextRunner.withPropertyValues("org.tbk.tor.virtual-port=" + virtualPort).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            assertThat(causalChainMessages(context.getStartupFailure()),
                    containsString("'virtualPort' must be greater than zero"));
        });
    }

    @Test
    void hiddenServicePropertiesValid() {
        HiddenServiceProperties properties = new HiddenServiceProperties("hs-dir", null, null, 8080);

        Errors errors = validate(properties, properties);

        assertThat(errors.getAllErrors(), is(empty()));
        assertThat(properties.getVirtualPort(), is(80));
        assertThat(properties.getHost(), is(notNullValue()));
    }

    @Test
    void hiddenServicePropertiesInvalid() {
        HiddenServiceProperties properties = new HiddenServiceProperties(" ", 0, " ", 0);

        Errors errors = validate(properties, properties);

        assertThat(errors.getFieldError("directory").getCode(), is("directory.invalid"));
        assertThat(errors.getFieldError("host").getCode(), is("host.invalid"));
        assertThat(errors.getFieldError("port").getCode(), is("port.invalid"));
        assertThat(errors.getFieldError("virtualPort").getCode(), is("virtualPort.invalid"));
    }

    @Test
    void hiddenServicePropertiesRejectWhitespaces() {
        HiddenServiceProperties properties = new HiddenServiceProperties("hs dir", 80, "local host", 8080);

        Errors errors = validate(properties, properties);

        List<String> fields = errors.getFieldErrors().stream().map(it -> it.getField()).toList();
        assertThat(fields, containsInAnyOrder("directory", "host"));
        assertThat(errors.getFieldError("directory").getCode(), is("directory.unsupported"));
        assertThat(errors.getFieldError("host").getCode(), is("host.unsupported"));
    }

    @Test
    void hiddenServicePropertiesRejectHostWithWhitespaces() {
        HiddenServiceProperties properties = new HiddenServiceProperties("hs-dir", 80, "local host", 8080);

        Errors errors = validate(properties, properties);

        assertThat(errors.getFieldErrorCount(), is(1));
        assertThat(errors.getFieldError("host").getCode(), is("host.unsupported"));
    }
}
