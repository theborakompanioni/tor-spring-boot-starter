package org.tbk.tor.spring.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.AbstractApplicationContextRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.config.TorAutoConfigProperties.Mode;
import org.tbk.tor.spring.config.TorOnionServiceAutoConfigurationTest.ServletWebServerContext;
import org.tbk.tor.spring.config.TorOnionServiceAutoConfigurationTest.TorPropertiesConfiguration;

import java.net.InetSocketAddress;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

/**
 * The beans must fit the mode of the properties, however it is written: otherwise, an application that is meant to use an
 * external tor could be published.
 */
class OnModeConditionTest {

    // spring boot only tolerates empty values in the property source with the name of the environment variables
    private static <R extends AbstractApplicationContextRunner<R, ?, ?>> R withEnvironmentVariable(R runner, String mode) {
        Map<String, Object> variables = mode == null ? Map.of() : Map.of("ORG_TBK_TOR_MODE", mode);
        return runner.withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables)));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "unset", value = {
            "unset, EMBEDDED",
            "'', EMBEDDED",
            "embedded, EMBEDDED",
            "external, EXTERNAL",
            "EXTERNAL, EXTERNAL",
            "'external ', EXTERNAL",
            "' external', EXTERNAL",
            "ex-ternal, EXTERNAL",
            "'embedded ', EMBEDDED"
    })
    void itShouldAgreeWithTheProperties(String variable, Mode mode) {
        withEnvironmentVariable(new ApplicationContextRunner(), variable)
                .withUserConfiguration(TorAutoConfiguration.class)
                // keeps the starter from starting tor: the stall policy of the embedded tor is configured nevertheless
                .withBean("myTorClient", TorClient.class, () -> new ExternalTorClient(new InetSocketAddress("127.0.0.1", 9999)))
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorAutoConfigProperties.class).mode(), is(mode));
                    assertThat(context.containsBean("torBootstrapStallPolicy"), is(mode == Mode.EMBEDDED));
                });

        withEnvironmentVariable(new WebApplicationContextRunner(ServletWebServerContext::new), variable)
                .withUserConfiguration(TorPropertiesConfiguration.class, TorOnionServiceAutoConfiguration.class)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.containsBean("applicationOnionServiceDefinition"), is(mode == Mode.EMBEDDED));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"external", "EXTERNAL", "external ", " external", "ex-ternal"})
    void itShouldConnectToTheExternalTor(String variable) {
        withEnvironmentVariable(new ApplicationContextRunner(), variable)
                .withUserConfiguration(TorAutoConfiguration.class)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorClient.class), is(instanceOf(ExternalTorClient.class)));
                });
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void itShouldTellWhichModesExistIfTheModeIsUnknown(CapturedOutput output) {
        SpringApplicationBuilder application = new SpringApplicationBuilder(TorAutoConfiguration.class).web(WebApplicationType.NONE);

        assertThrows(RuntimeException.class, () -> application.run("--org.tbk.tor.mode=extern"));

        assertThat(output.getAll(), stringContainsInOrder(
                "APPLICATION FAILED TO START", "org.tbk.tor.mode", "\"extern\"", "EMBEDDED", "EXTERNAL"));
    }
}
