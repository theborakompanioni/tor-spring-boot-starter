package org.tbk.tor.spring.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.CompositeHealthContributor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthContributor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests what health and info tell, without starting Tor.
 */
class TorHealthContributorAutoConfigurationTest {
    private static final String TOR_HEALTH = "torHealthContributor";
    private static final String ONION_HEALTH = "onionServiceHealthContributor";
    private static final String TOR_INFO = "torInfoContributor";

    @TempDir
    Path directory;

    private FakeSocks5Server tor;

    private ApplicationContextRunner contextRunner;

    @BeforeEach
    void setUp() throws IOException {
        this.tor = new FakeSocks5Server();
        this.contextRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        TorAutoConfiguration.class,
                        TorOnionServiceAutoConfiguration.class,
                        TorHealthContributorAutoConfiguration.class
                ));
    }

    @AfterEach
    void tearDown() throws IOException {
        this.tor.close();
    }

    private ApplicationContextRunner externalMode() {
        return contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-port=" + tor.getAddress().getPort());
    }

    private OnionServiceDefinition onionService(String name) throws IOException {
        Path onionServiceDirectory = Files.createDirectories(directory.resolve(name));
        Files.writeString(onionServiceDirectory.resolve("hostname"), name + ".onion\n", StandardCharsets.UTF_8);
        return OnionServiceDefinition.builder()
                .directory(onionServiceDirectory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    private ApplicationContextRunner withOnionService(ApplicationContextRunner runner, String name) throws IOException {
        OnionServiceDefinition onionService = onionService(name);
        return runner.withBean(name, OnionServiceDefinition.class, () -> onionService);
    }

    private static Health health(ApplicationContext context, String beanName) {
        return context.getBean(beanName, HealthIndicator.class).health();
    }

    private static Map<String, Object> info(ApplicationContext context) {
        Info.Builder builder = new Info.Builder();
        context.getBeansOfType(InfoContributor.class).values().forEach(it -> it.contribute(builder));
        return builder.build().getDetails();
    }

    @Test
    void itShouldTellThatExternalTorIsAvailable() {
        externalMode().run(context -> {
            String socksAddress = "127.0.0.1:" + tor.getAddress().getPort();

            Health health = health(context, TOR_HEALTH);
            assertThat(health.getStatus(), is(Status.UP));
            assertThat(health.getDetails(), is(Map.of("mode", "external", "socksAddress", socksAddress)));
            assertThat(info(context), is(Map.of("tor", Map.of("mode", "external", "socksAddress", socksAddress, "onionServices", List.of()))));
            assertThat("there are no onion services", context.containsBean(ONION_HEALTH), is(false));
        });
    }

    @Test
    void itShouldTellThatExternalTorIsNotAvailable() throws IOException {
        tor.close();

        externalMode().run(context -> {
            assertThat(health(context, TOR_HEALTH).getStatus(), is(Status.DOWN));
            assertThat(info(context).keySet(), contains("tor"));
        });
    }

    @Test
    void itShouldTellWhetherEmbeddedTorHasPublishedOnionServices() throws IOException {
        EmbeddedTorClient embeddedTor = mock(EmbeddedTorClient.class);
        when(embeddedTor.getSocksAddress()).thenReturn(tor.getAddress());

        withOnionService(contextRunner, "service").withBean("torClient", EmbeddedTorClient.class, () -> embeddedTor).run(context -> {
            assertThat(health(context, TOR_HEALTH).getStatus(), is(Status.UP));
            assertThat(health(context, TOR_HEALTH).getDetails().get("mode"), is("embedded"));

            assertThat(health(context, ONION_HEALTH).getStatus(), is(new Status("STARTING")));
            assertThat(info(context).get("tor").toString(), containsString("published=false"));

            when(embeddedTor.isPublished(any())).thenReturn(true);
            assertThat(health(context, ONION_HEALTH).getStatus(), is(Status.UP));
            assertThat(info(context).get("tor").toString(), containsString("published=true"));
        });
    }

    @Test
    void itShouldSupportUserDefinedTorClients() {
        contextRunner.withBean("myTorClient", TorClient.class, () -> tor::getAddress).run(context -> {
            assertThat(health(context, TOR_HEALTH).getStatus(), is(Status.UP));
            assertThat(health(context, TOR_HEALTH).getDetails().get("mode"), is("custom"));
            assertThat(info(context).get("tor").toString(), containsString("mode=custom"));
        });
    }

    @Test
    void itShouldTellTheModeByTheClientInsteadOfTheProperty() {
        TorClient userDefined = new ExternalTorClient(new InetSocketAddress("127.0.0.1", tor.getAddress().getPort()));

        contextRunner.withPropertyValues("org.tbk.tor.mode=embedded").withBean("myTorClient", TorClient.class, () -> userDefined).run(context -> {
            assertThat(health(context, TOR_HEALTH).getDetails().get("mode"), is("external"));
            assertThat(info(context).get("tor").toString(), containsString("mode=external"));
        });
    }

    @Test
    void itShouldNotContributeIfThereAreSeveralTorClients() {
        contextRunner.withBean("torA", TorClient.class, () -> tor::getAddress)
                .withBean("torB", TorClient.class, () -> tor::getAddress)
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.containsBean(TOR_HEALTH), is(false));
                    assertThat(context.containsBean(TOR_INFO), is(false));
                });
    }

    @Test
    void itShouldNotKnowWhetherExternalTorHasPublishedOnionServices() throws IOException {
        withOnionService(externalMode(), "sidecar").run(context -> {
            assertThat(context.getBeansOfType(OnionServicePublicationStatus.class).values(), is(empty()));

            Health health = health(context, ONION_HEALTH);
            assertThat(health.getStatus(), is(Status.UNKNOWN));
            assertThat(health.getDetails(), is(Map.of("name", "sidecar", "url", "http://sidecar.onion")));
        });
    }

    @Test
    void itShouldUseUserDefinedPublicationStatus() throws IOException {
        withOnionService(externalMode(), "sidecar")
                .withBean(OnionServicePublicationStatus.class, () -> _ -> true)
                .run(context -> assertThat(health(context, ONION_HEALTH).getStatus(), is(Status.UP)));
    }

    @Test
    void itShouldNotKnowWhetherOnionServicesArePublishedIfUserDefinedStatusThrows() throws IOException {
        withOnionService(externalMode(), "sidecar")
                .withBean(OnionServicePublicationStatus.class, () -> _ -> {
                    throw new IllegalStateException("boom");
                })
                .run(context -> {
                    Health health = health(context, ONION_HEALTH);
                    assertThat(health.getStatus(), is(Status.UNKNOWN));
                    assertThat(health.getDetails(), is(Map.of("name", "sidecar", "url", "http://sidecar.onion")));
                    assertThat(info(context).get("tor").toString(), allOf(containsString("http://sidecar.onion"), not(containsString("published"))));
                });
    }

    @Test
    void itShouldContributeTheHealthOfEachOnionService() throws IOException {
        withOnionService(withOnionService(externalMode(), "first"), "second").run(context -> {
            CompositeHealthContributor composite = context.getBean(ONION_HEALTH, CompositeHealthContributor.class);

            assertThat(composite.getContributor("first"), is(instanceOf(HealthIndicator.class)));
            assertThat(composite.getContributor("second"), is(instanceOf(HealthIndicator.class)));
        });
    }

    @ParameterizedTest
    @CsvSource({
            "management.health.tor.enabled," + TOR_HEALTH,
            "management.health.onion-service.enabled," + ONION_HEALTH,
            "management.health.onionService.enabled," + ONION_HEALTH,
            "management.info.tor.enabled," + TOR_INFO
    })
    void itShouldBePossibleToSwitchOff(String property, String beanName) throws IOException {
        ApplicationContextRunner runner = withOnionService(externalMode(), "sidecar");

        runner.withPropertyValues(property + "=true").run(context ->
                assertThat(context.getBeanNamesForType(Object.class), is(hasItemInArray(beanName))));
        runner.withPropertyValues(property + "=false").run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBeanNamesForType(Object.class), is(not(hasItemInArray(beanName))));
        });
    }

    @Test
    void itShouldBePossibleToSwitchOffByEnvironmentVariable() throws IOException {
        withOnionService(externalMode(), "sidecar")
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment",
                                Map.of("MANAGEMENT_HEALTH_ONIONSERVICE_ENABLED", "false"))))
                .run(context -> assertThat(context.containsBean(ONION_HEALTH), is(false)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"onionServiceHealthIndicator", "onionServiceHealthContributor"})
    void itShouldBackOffIfUserDefinesOnionHealth(String beanName) throws IOException {
        HealthIndicator userDefined = () -> Health.up().build();

        withOnionService(externalMode(), "sidecar").withBean(beanName, HealthIndicator.class, () -> userDefined).run(context -> {
            assertThat(context.getBeansOfType(HealthContributor.class).keySet(), containsInAnyOrder(TOR_HEALTH, beanName));
            assertThat(context.getBean(beanName), is(sameInstance(userDefined)));
        });
    }

    @Test
    void itShouldBackOffIfUserDefinesTorHealthOrInfo() {
        HealthIndicator health = () -> Health.up().build();
        InfoContributor info = _ -> {
        };

        externalMode()
                .withBean("torHealthIndicator", HealthIndicator.class, () -> health)
                .withBean(TOR_INFO, InfoContributor.class, () -> info)
                .run(context -> {
                    assertThat(context.getBeansOfType(HealthContributor.class).keySet(), contains("torHealthIndicator"));
                    assertThat(context.getBean(InfoContributor.class), is(sameInstance(info)));
                });
    }

    @Test
    void itShouldContributeNothingIfDisabled() throws IOException {
        withOnionService(externalMode(), "sidecar").withPropertyValues("org.tbk.tor.enabled=false").run(context -> {
            assertThat(context.getBeansOfType(HealthContributor.class), is(anEmptyMap()));
            assertThat(context.getBeansOfType(InfoContributor.class), is(anEmptyMap()));
        });
    }

    @Test
    void itShouldStartWithoutActuator() throws IOException {
        withOnionService(externalMode(), "sidecar")
                .withClassLoader(new FilteredClassLoader("org.springframework.boot.actuate", "org.springframework.boot.health"))
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorClient.class), is(notNullValue()));
                    assertThat(context.containsBean(TOR_HEALTH), is(false));
                    assertThat(context.containsBean(TOR_INFO), is(false));
                });
    }

    @Test
    void itShouldTellHealthWithoutInfoEndpoint() {
        // spring boot has a module for health only
        externalMode().withClassLoader(new FilteredClassLoader("org.springframework.boot.actuate")).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.containsBean(TOR_HEALTH), is(true));
            assertThat(context.containsBean(TOR_INFO), is(false));
        });
    }
}
