package org.tbk.tor.spring.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.socks.FakeSocks5Server;
import org.tbk.tor.spring.actuate.OnionServicePublicationStatus;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorMetricsAutoConfigurationTest {
    private static final String AVAILABLE = "tor.available";
    private static final String PUBLISHED = "tor.onion.service.published";

    private FakeSocks5Server tor;

    private ApplicationContextRunner contextRunner;

    @BeforeEach
    void setUp() throws IOException {
        this.tor = new FakeSocks5Server();
        this.contextRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        TorAutoConfiguration.class,
                        TorMetricsAutoConfiguration.class,
                        MetricsAutoConfiguration.class,
                        SimpleMetricsExportAutoConfiguration.class
                ))
                .withPropertyValues(
                        "org.tbk.tor.mode=external",
                        "org.tbk.tor.external.socks-port=" + tor.getAddress().getPort());
    }

    @AfterEach
    void tearDown() throws IOException {
        this.tor.close();
    }

    private static OnionServiceDefinition onionService(String name) {
        return OnionServiceDefinition.builder()
                .name(name)
                .directory(new File("build/tmp/does-not-exist"))
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    @Test
    void itShouldTellWhetherTorIsAvailable() {
        contextRunner.run(context -> {
            Gauge available = context.getBean(MeterRegistry.class).get(AVAILABLE).gauge();

            assertThat(available.value(), is(1.0));
            tor.close();
            assertThat(available.value(), is(0.0));
        });
    }

    @Test
    void itShouldTellWhetherOnionServicesArePublished() {
        AtomicBoolean published = new AtomicBoolean();

        contextRunner
                .withBean("a", OnionServiceDefinition.class, () -> onionService("service-a"))
                .withBean("b", OnionServiceDefinition.class, () -> onionService("service-b"))
                .withBean(OnionServicePublicationStatus.class, () -> it -> it.getName().equals("service-a") && published.get())
                .run(context -> {
                    MeterRegistry registry = context.getBean(MeterRegistry.class);
                    Gauge serviceA = registry.get(PUBLISHED).tag("name", "service-a").gauge();
                    Gauge serviceB = registry.get(PUBLISHED).tag("name", "service-b").gauge();

                    assertThat(serviceA.value(), is(0.0));
                    published.set(true);
                    assertThat(serviceA.value(), is(1.0));
                    assertThat(serviceB.value(), is(0.0));
                });
    }

    @Test
    void itShouldNotTellWhetherOnionServicesArePublishedIfItCannotBeObserved() {
        contextRunner.withBean(OnionServiceDefinition.class, () -> onionService("sidecar")).run(context -> {
            assertThat(context.getStartupFailure(), is(nullValue()));
            assertThat(context.getBean(MeterRegistry.class).find(PUBLISHED).gauges(), is(empty()));
            assertThat(context.getBean(MeterRegistry.class).find(AVAILABLE).gauges(), hasSize(1));
        });
    }

    @Test
    void itShouldStartWithoutMicrometer() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TorAutoConfiguration.class, TorMetricsAutoConfiguration.class))
                .withPropertyValues("org.tbk.tor.mode=external")
                .withClassLoader(new FilteredClassLoader("io.micrometer"))
                .run(context -> {
                    assertThat(context.getStartupFailure(), is(nullValue()));
                    assertThat(context.getBean(TorClient.class), is(notNullValue()));
                    assertThat(context.getBeansOfType(TorMetricsAutoConfiguration.class), is(anEmptyMap()));
                });
    }

    @Test
    void itShouldHaveNoMetricsIfDisabled() {
        contextRunner.withPropertyValues("org.tbk.tor.enabled=false").run(context ->
                assertThat(context.getBean(MeterRegistry.class).find(AVAILABLE).gauges(), is(empty())));
    }
}
