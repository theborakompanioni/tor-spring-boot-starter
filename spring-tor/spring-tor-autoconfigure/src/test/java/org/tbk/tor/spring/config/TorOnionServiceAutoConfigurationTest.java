package org.tbk.tor.spring.config;

import com.acme.DownstreamAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.RandomValuePropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.autoconfigure.reactive.TomcatReactiveWebServerAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.reactive.context.AnnotationConfigReactiveWebServerApplicationContext;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.ConfigurableWebApplicationContext;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;

import java.io.File;
import java.net.InetSocketAddress;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * Tests whether the application is published, without starting Tor: {@link TorAutoConfiguration} is not registered.
 */
@ExtendWith(OutputCaptureExtension.class)
class TorOnionServiceAutoConfigurationTest {
    private static final String BEAN_NAME = "applicationOnionServiceDefinition";
    private static final String NOT_PUBLISHED = "The application is not published as onion service";

    private final WebApplicationContextRunner contextRunner = withWebServer(new WebApplicationContextRunner(ServletWebServerContext::new));

    private static WebApplicationContextRunner withWebServer(WebApplicationContextRunner runner) {
        return runner.withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(
                        TomcatServletWebServerAutoConfiguration.class,
                        TorOnionServiceAutoConfiguration.class
                ));
    }

    @Test
    void itShouldPublishOnDefaultPortIfServerPortIsUnset(CapturedOutput output) {
        contextRunner.run(context -> {
            assertPublished(context, 8080);
            assertThat(output.getOut(), containsString("port 8080"));
            assertThat(output.getOut(), containsString("org.tbk.tor.auto-publish-enabled=false"));
            assertThat(output.getOut(), not(containsString(NOT_PUBLISHED)));
        });
    }

    @Test
    void itShouldPublishOnDefaultPortIfServerPortIsEmpty() {
        // e.g. an empty environment variable SERVER_PORT
        contextRunner.withPropertyValues("server.port=").run(context -> assertPublished(context, 8080));
    }

    @Test
    void itShouldPublishOnConfiguredPort() {
        contextRunner.withPropertyValues("server.port=13337").run(context -> assertPublished(context, 13337));
    }

    @Test
    void itShouldPublishThePortTheWebServerUsesIfItIsARandomValue() {
        // every lookup of the property returns another value: the port must be the one of the web server
        contextRunner.withInitializer(context -> RandomValuePropertySource.addToEnvironment(context.getEnvironment()))
                .withPropertyValues("server.port=${random.int[10000,60000]}")
                .run(context -> assertPublished(context, context.getBean(ServerProperties.class).getPort()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void itShouldNotPublishIfPortIsUnknown(String port, CapturedOutput output) {
        contextRunner.withPropertyValues("server.port=" + port).run(context -> {
            assertNotPublished(context, "'server.port' is " + port);
            assertLogged(output, "INFO", "'server.port' is " + port);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"server.ssl.key-store=classpath:keystore.p12", "server.ssl.bundle=web"})
    void itShouldNotPublishIfWebServerUsesTls(String property, CapturedOutput output) {
        contextRunner.withPropertyValues(property).run(context -> {
            assertNotPublished(context, "TLS");
            assertLogged(output, "WARN", "TLS");
        });
    }

    @Test
    void itShouldPublishIfTlsIsDisabled() {
        contextRunner.withPropertyValues("server.ssl.enabled=false", "server.ssl.key-store=classpath:keystore.p12")
                .run(context -> assertPublished(context, 8080));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0.0.0.0", "::", "127.0.0.1"})
    void itShouldPublishIfWebServerIsReachableAtLocalhost(String address) {
        contextRunner.withPropertyValues("server.address=" + address).run(context -> assertPublished(context, 8080));
    }

    @ParameterizedTest
    @CsvSource({"::1,0:0:0:0:0:0:0:1", "127.0.0.2,127.0.0.2", "192.0.2.1,192.0.2.1"})
    void itShouldNotPublishIfWebServerIsNotReachableAtLocalhost(String address, String expected, CapturedOutput output) {
        contextRunner.withPropertyValues("server.address=" + address).run(context -> {
            assertNotPublished(context, expected);
            assertLogged(output, "WARN", expected);
        });
    }

    @Test
    void itShouldNotPublishInMockWebEnvironment(CapturedOutput output) {
        // as in a plain @SpringBootTest
        withWebServer(new WebApplicationContextRunner()).withPropertyValues("server.port=13337").run(context -> {
            assertNotPublished(context, "no embedded web server");
            assertLogged(output, "INFO", "no embedded web server");
        });
    }

    @Test
    void itShouldNotPublishIfDeployedToAServletContainer(CapturedOutput output) {
        // a war deployment: the same type of application context, but the container runs the web server
        contextRunner.withInitializer(context -> ((ConfigurableWebApplicationContext) context).setServletContext(new MockServletContext()))
                .run(context -> {
                    assertNotPublished(context, "no embedded web server");
                    assertLogged(output, "INFO", "no embedded web server");
                });
    }

    @Test
    void itShouldPublishRegardlessOfTheAutoConfigurationOrder() {
        contextRunner.withConfiguration(AutoConfigurations.of(DownstreamAutoConfiguration.class))
                .withPropertyValues("server.port=13337")
                .run(context -> {
                    List<String> beanNames = List.of(context.getBeanDefinitionNames());
                    assertThat("tor is configured before the web server",
                            beanNames.indexOf(TorOnionServiceAutoConfiguration.class.getName()),
                            is(lessThan(beanNames.indexOf(TomcatServletWebServerAutoConfiguration.class.getName()))));
                    assertPublished(context, 13337);
                });
    }

    @Test
    void itShouldPublishWithoutTheWebServerAutoConfigurationOfSpringBoot() {
        // e.g. an application that excludes it and configures the web server itself
        new WebApplicationContextRunner(ServletWebServerContext::new)
                .withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(TorOnionServiceAutoConfiguration.class))
                .withPropertyValues("server.port=13337")
                .run(context -> assertPublished(context, 13337));
    }

    @Test
    void itShouldPublishReactiveApplication() {
        new ReactiveWebApplicationContextRunner(ReactiveWebServerContext::new)
                .withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(
                        TomcatReactiveWebServerAutoConfiguration.class,
                        TorOnionServiceAutoConfiguration.class
                ))
                .run(context -> assertPublished(context, 8080));
    }

    @Test
    void itShouldNotPublishReactiveApplicationInMockWebEnvironment(CapturedOutput output) {
        new ReactiveWebApplicationContextRunner()
                .withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(TorOnionServiceAutoConfiguration.class))
                .run(context -> {
                    assertNotPublished(context, "no embedded web server");
                    assertLogged(output, "INFO", "no embedded web server");
                });
    }

    @Test
    void itShouldNotPublishNonWebApplication(CapturedOutput output) {
        new ApplicationContextRunner()
                .withUserConfiguration(TorPropertiesConfiguration.class)
                .withConfiguration(AutoConfigurations.of(TorOnionServiceAutoConfiguration.class))
                .run(context -> assertSilentlyNotPublished(context, output));
    }

    @Test
    void itShouldNotPublishWithUserDefinedTorClient(CapturedOutput output) {
        contextRunner.withBean("myTorClient", TorClient.class, () -> new ExternalTorClient(new InetSocketAddress("127.0.0.1", 9999)))
                .run(context -> {
                    assertNotPublished(context, "TorClient");
                    assertLogged(output, "INFO", "TorClient");
                });
    }

    @Test
    void itShouldNotPublishWithUserDefinedOnionService(CapturedOutput output) {
        OnionServiceDefinition userDefined = OnionServiceDefinition.builder()
                .directory(new File("build/tmp/user-defined"))
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8081)
                .build();

        // e.g. a plain http connector of an application that uses tls: there is nothing to warn about
        contextRunner.withPropertyValues("server.ssl.bundle=web")
                .withBean("myOnionService", OnionServiceDefinition.class, () -> userDefined)
                .run(context -> {
                    assertSilentlyNotPublished(context, output);
                    assertThat(context.getBean(OnionServiceDefinition.class), is(sameInstance(userDefined)));
                    assertThat(conditionReport(context), containsString("OnionServiceDefinition"));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.tbk.tor.enabled=false",
            "org.tbk.tor.auto-publish-enabled=false",
            "org.tbk.tor.mode=external"
    })
    void itShouldNotPublishIfTheUserChoseSo(String property, CapturedOutput output) {
        // the web server could not be published either, but the user does not want to know
        contextRunner.withPropertyValues(property, "server.ssl.bundle=web", "server.port=0")
                .run(context -> assertSilentlyNotPublished(context, output));
    }

    private static void assertPublished(ConfigurableApplicationContext context, int port) {
        OnionServiceDefinition onionService = context.getBean(BEAN_NAME, OnionServiceDefinition.class);
        assertThat(onionService.getPort(), is(port));
        assertThat(onionService.getHost(), is("127.0.0.1"));
        assertThat(onionService.getVirtualPort(), is(80));
    }

    private static void assertNotPublished(ConfigurableApplicationContext context, String reason) {
        assertThat(context.containsBean(BEAN_NAME), is(false));
        assertThat(conditionReport(context), containsString(reason));
    }

    private static void assertSilentlyNotPublished(ConfigurableApplicationContext context, CapturedOutput output) {
        assertThat(context.containsBean(BEAN_NAME), is(false));
        assertThat(output.getAll(), not(containsString("onion service")));
    }

    private static void assertLogged(CapturedOutput output, String level, String reason) {
        assertThat(output.getAll().lines().filter(it -> it.contains(NOT_PUBLISHED)).toList(),
                contains(allOf(containsString(level), containsString(reason))));
    }

    private static String conditionReport(ConfigurableApplicationContext context) {
        return ConditionEvaluationReport.get(context.getBeanFactory()).getConditionAndOutcomesBySource()
                .get(TorOnionServiceAutoConfiguration.class.getName() + "#" + BEAN_NAME).stream()
                .map(it -> it.getOutcome().getMessage())
                .toList()
                .toString();
    }

    @EnableConfigurationProperties(TorAutoConfigProperties.class)
    static class TorPropertiesConfiguration {
    }

    /**
     * The application context of a servlet application with an embedded web server, which is not started.
     */
    static class ServletWebServerContext extends AnnotationConfigServletWebServerApplicationContext {
        @Override
        protected void onRefresh() {
            // do not start the web server
        }
    }

    /**
     * The application context of a reactive application with an embedded web server, which is not started.
     */
    static class ReactiveWebServerContext extends AnnotationConfigReactiveWebServerApplicationContext {
        @Override
        protected void onRefresh() {
            // do not start the web server
        }
    }
}
