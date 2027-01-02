package org.tbk.tor.spring.config;

import com.google.common.base.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.tbk.tor.embedded.BootstrapStallPolicy;
import org.tbk.tor.spring.config.TorAutoConfigProperties.Mode;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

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

    @Test
    void itShouldApplyDefaults() {
        this.contextRunner.run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.enabled(), is(true));
            assertThat(properties.workingDirectory(), is("tor-working-dir"));
            assertThat(properties.autoPublishEnabled(), is(true));
            assertThat(properties.virtualPort(), is(80));
            assertThat(properties.startupTimeout(), is(Duration.ofSeconds(120)));
            assertThat(properties.onionLocationHeader().enabled(), is(true));
            assertThat(properties.onionLocationHeader().allowOnLocalhostHttp(), is(false));
            assertThat(properties.health().timeout(), is(Duration.ofSeconds(30)));
            assertThat(properties.health().path(), is(nullValue()));
            assertThat(properties.mode(), is(Mode.EMBEDDED));
            assertThat(properties.external().socksHost(), is("127.0.0.1"));
            assertThat(properties.external().socksPort(), is(9050));
            assertThat(properties.embedded().restartOnStall(), is(true));
            assertThat("the default of the embedded module",
                    properties.embedded().stallTimeout(), is(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT));
        });
    }

    @Test
    void itShouldKeepTheOtherDefaultsOfAGroupIfOnlyOneOfItsPropertiesIsSet() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.onion-location-header.allow-on-localhost-http=true"
        ).run(context -> {
            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.onionLocationHeader().allowOnLocalhostHttp(), is(true));
            assertThat(properties.onionLocationHeader().enabled(), is(true));
        });
    }

    @Test
    void itShouldApplyDefaultsIfEnvironmentVariablesAreEmpty() {
        // e.g. `ORG_TBK_TOR_VIRTUAL_PORT: ${VIRTUAL_PORT:-}` in a compose file
        Map<String, Object> emptyVariables = Stream.of(
                "ORG_TBK_TOR_ENABLED",
                "ORG_TBK_TOR_MODE",
                "ORG_TBK_TOR_STARTUP_TIMEOUT",
                "ORG_TBK_TOR_AUTO_PUBLISH_ENABLED",
                "ORG_TBK_TOR_VIRTUAL_PORT",
                "ORG_TBK_TOR_EMBEDDED_RESTART_ON_STALL",
                "ORG_TBK_TOR_EMBEDDED_STALL_TIMEOUT",
                "ORG_TBK_TOR_EXTERNAL_SOCKS_PORT",
                "ORG_TBK_TOR_HEALTH_TIMEOUT",
                "ORG_TBK_TOR_ONION_LOCATION_HEADER_ENABLED",
                "ORG_TBK_TOR_ONION_LOCATION_HEADER_ALLOW_ON_LOCALHOST_HTTP"
        ).collect(toMap(identity(), _ -> ""));

        this.contextRunner.run(defaults -> this.contextRunner
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        // spring boot only tolerates empty values in the property source with this name
                        SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, emptyVariables)))
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorAutoConfigProperties.class), is(defaults.getBean(TorAutoConfigProperties.class)));
                }));
    }

    @Test
    void itShouldRejectUnknownProperties() {
        this.contextRunner.withPropertyValues("org.tbk.tor.virtual-prt=443").run(context ->
                assertThat(causalChainMessages(context.getStartupFailure()), containsString("org.tbk.tor.virtual-prt")));
    }

    @Test
    void itShouldBindEmbeddedSettings() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.embedded.restart-on-stall=false",
                "org.tbk.tor.embedded.stall-timeout=45"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.embedded().restartOnStall(), is(false));
            assertThat("a number without unit is seconds", properties.embedded().stallTimeout(), is(Duration.ofSeconds(45)));
        });
    }

    @Test
    void itShouldBindStallTimeoutWithoutJudgingIt() {
        // it is judged where it is used (see TorAutoConfigurationTest): not at all with a user-defined policy or tor client
        this.contextRunner.withPropertyValues("org.tbk.tor.embedded.stall-timeout=0s").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBean(TorAutoConfigProperties.class).embedded().stallTimeout(), is(Duration.ZERO));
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
            assertThat(properties.mode(), is(Mode.EXTERNAL));
            assertThat(properties.external().socksHost(), is("tor"));
            assertThat(properties.external().socksPort(), is(9150));
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 65536})
    void itShouldRejectInvalidExternalSettingsInExternalMode(int socksPort) {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-host= ",
                "org.tbk.tor.external.socks-port=" + socksPort
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            String messages = causalChainMessages(context.getStartupFailure());
            assertThat(messages, containsString("'org.tbk.tor.external.socks-host' must not be empty"));
            assertThat(messages, containsString("'org.tbk.tor.external.socks-port' must be between 1 and 65535"));
        });
    }

    @Test
    void itShouldRejectSocksHostWithWhitespaces() {
        this.contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-host=my tor"
        ).run(context -> assertThat(causalChainMessages(context.getStartupFailure()),
                containsString("'org.tbk.tor.external.socks-host' must not contain whitespaces")));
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
                "org.tbk.tor.working-directory=my tor dir",
                "org.tbk.tor.auto-publish-enabled=false",
                "org.tbk.tor.virtual-port=443",
                "org.tbk.tor.startup-timeout=5s",
                "org.tbk.tor.health.timeout=7s",
                "org.tbk.tor.health.path=/actuator/health"
        ).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));

            TorAutoConfigProperties properties = context.getBean(TorAutoConfigProperties.class);
            assertThat(properties.workingDirectory(), is("my tor dir"));
            assertThat(properties.autoPublishEnabled(), is(false));
            assertThat(properties.virtualPort(), is(443));
            assertThat(properties.startupTimeout(), is(Duration.ofSeconds(5)));
            assertThat(properties.health().timeout(), is(Duration.ofSeconds(7)));
            assertThat(properties.health().path(), is("/actuator/health"));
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
            assertThat(properties.startupTimeout(), is(Duration.ofSeconds(5)));
            assertThat(properties.health().timeout(), is(Duration.ofSeconds(7)));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void itShouldRejectBlankWorkingDirectory(String workingDirectory) {
        this.contextRunner.withPropertyValues("org.tbk.tor.working-directory=" + workingDirectory).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            assertThat(causalChainMessages(context.getStartupFailure()),
                    containsString("'org.tbk.tor.working-directory' must not be empty"));
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 65536})
    void itShouldRejectInvalidVirtualPort(int virtualPort) {
        this.contextRunner.withPropertyValues("org.tbk.tor.virtual-port=" + virtualPort).run(context -> {
            assertThat(context.getStartupFailure(), is(notNullValue()));
            assertThat(causalChainMessages(context.getStartupFailure()),
                    containsString("'org.tbk.tor.virtual-port' must be between 1 and 65535"));
        });
    }
}
