package com.example.plain;

import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.SpringVersion;
import org.springframework.util.ClassUtils;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.tbk.tor.spring.config.TorAutoConfiguration;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.jar.JarFile;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * The application in its tests: no Tor is started.
 */
@SpringBootTest(properties = "org.tbk.tor.mode=external")
class PlainApplicationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private Downloads downloads;

    @Test
    void itShouldUseTheRunningTor() {
        assertThat(context.getBean(TorClient.class).getSocksAddress(), is(new InetSocketAddress("127.0.0.1", 9050)));
        assertThat(context.getBeansOfType(OnionServiceDefinition.class), is(anEmptyMap()));
    }

    @Test
    void itShouldKeepTheHttpClientOfTheApplication(@Autowired CloseableHttpClient injectedByType,
                                                   @Autowired @Qualifier("torHttpClient") CloseableHttpClient torHttpClient) {
        assertThat(injectedByType, is(sameInstance(context.getBean("httpClient"))));
        assertThat(downloads.client(false), is(sameInstance(injectedByType)));

        assertThat(torHttpClient, is(not(sameInstance(injectedByType))));
        assertThat(downloads.client(true), is(sameInstance(torHttpClient)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.springframework.web.context.WebApplicationContext",
            "org.springframework.boot.actuate.endpoint.annotation.Endpoint",
            "org.springframework.boot.health.contributor.HealthContributor",
            "io.micrometer.core.instrument.MeterRegistry"
    })
    void itShouldNotGetWhatItDidNotAskFor(String className) {
        assertThat(ClassUtils.isPresent(className, null), is(false));
    }

    @Test
    void itShouldKeepTheVersionsOfSpringBootAndSpringItHasChosen() {
        assertThat(SpringBootVersion.getVersion(), is(System.getProperty("expected.spring-boot")));
        assertThat(SpringVersion.getVersion(), is(System.getProperty("expected.spring-core")));
    }

    // IDEs read it from the jar
    @Test
    void itShouldGetTheMetadataOfTheProperties() throws IOException {
        String jar = TorAutoConfiguration.class.getProtectionDomain().getCodeSource().getLocation().getPath();
        try (JarFile jarFile = new JarFile(Path.of(jar).toFile())) {
            String metadata = new String(
                    jarFile.getInputStream(jarFile.getEntry("META-INF/spring-configuration-metadata.json")).readAllBytes(),
                    StandardCharsets.UTF_8);

            assertThat(metadata, allOf(
                    containsString("\"org.tbk.tor.mode\""),
                    containsString("Whether to publish the web server of the application as onion service."),
                    containsString("\"management.health.tor.enabled\"")));
        }
    }
}
