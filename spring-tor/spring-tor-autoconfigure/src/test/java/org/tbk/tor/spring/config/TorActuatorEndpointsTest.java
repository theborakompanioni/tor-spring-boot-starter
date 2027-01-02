package org.tbk.tor.spring.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.embedded.EmbeddedTorClient;
import org.tbk.tor.socks.FakeSocks5Server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests what an ordinary web application with all auto-configurations answers, without starting Tor.
 */
class TorActuatorEndpointsTest {

    @TempDir
    Path directory;

    private FakeSocks5Server tor;

    private EmbeddedTorClient embeddedTor;

    private WebApplicationContextRunner contextRunner;

    @EnableAutoConfiguration
    static class Application {
    }

    @BeforeEach
    void setUp() throws IOException {
        this.tor = new FakeSocks5Server();
        this.embeddedTor = mock(EmbeddedTorClient.class);
        when(embeddedTor.getSocksAddress()).thenReturn(new InetSocketAddress("127.0.0.1", tor.getAddress().getPort()));

        Files.writeString(directory.resolve("hostname"), "test.onion\n", StandardCharsets.UTF_8);
        OnionServiceDefinition onionService = OnionServiceDefinition.builder()
                .name("test")
                .directory(directory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8080)
                .build();

        this.contextRunner = new WebApplicationContextRunner()
                .withUserConfiguration(Application.class)
                .withBean(OnionServiceDefinition.class, () -> onionService)
                .withPropertyValues(
                        // the context runner does not publish the events of a started application
                        "management.endpoint.health.probes.enabled=false",
                        "management.endpoint.health.show-details=always",
                        "management.endpoints.web.exposure.include=health,info,metrics");
    }

    @AfterEach
    void tearDown() throws IOException {
        this.tor.close();
    }

    private WebApplicationContextRunner withEmbeddedTor() {
        return contextRunner.withBean("torClient", EmbeddedTorClient.class, () -> embeddedTor);
    }

    private static MockMvc mockMvc(WebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void itShouldAnswerWithOkWhileOnionServiceIsStarting() {
        withEmbeddedTor().run(context -> {
            MockMvc mockMvc = mockMvc(context);

            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("status").value("UP"))
                    .andExpect(jsonPath("components.tor.status").value("UP"))
                    .andExpect(jsonPath("components.onionService.status").value("STARTING"));
            mockMvc.perform(get("/actuator/health/onionService"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("status").value("STARTING"))
                    .andExpect(jsonPath("details.published").value(false));

            when(embeddedTor.isPublished(any())).thenReturn(true);
            mockMvc.perform(get("/actuator/health/onionService"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("status").value("UP"));
        });
    }

    @Test
    void itShouldAnswerWithServiceUnavailableIfTorDied() {
        withEmbeddedTor().run(context -> {
            doThrow(new IllegalStateException("Tor SOCKS proxy is not available")).when(embeddedTor).getSocksAddress();

            mockMvc(context).perform(get("/actuator/health"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("status").value("DOWN"))
                    .andExpect(jsonPath("components.tor.status").value("DOWN"))
                    .andExpect(jsonPath("components.tor.details.error").value("java.lang.IllegalStateException: Tor SOCKS proxy is not available"));
        });
    }

    @Test
    void itShouldAnswerWithOkIfPublicationCannotBeObserved() {
        contextRunner.withPropertyValues(
                "org.tbk.tor.mode=external",
                "org.tbk.tor.external.socks-port=" + tor.getAddress().getPort()
        ).run(context -> mockMvc(context).perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("status").value("UP"))
                .andExpect(jsonPath("components.onionService.status").value("UNKNOWN")));
    }

    @Test
    void itShouldAnswerWithTheDocumentedInfo() {
        withEmbeddedTor().run(context -> mockMvc(context).perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"tor":{"mode":"embedded","socksAddress":"127.0.0.1:%d",\
                        "onionServices":[{"name":"test","url":"http://test.onion","published":false}]}}"""
                        .formatted(tor.getAddress().getPort()))));
    }

    @Test
    void itShouldAnswerWithMetrics() {
        withEmbeddedTor().run(context -> {
            MockMvc mockMvc = mockMvc(context);

            mockMvc.perform(get("/actuator/metrics/tor.available"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("measurements[0].value").value(1.0));
            mockMvc.perform(get("/actuator/metrics/tor.onion.service.published"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("availableTags[0].tag").value("name"))
                    .andExpect(jsonPath("measurements[0].value").value(0.0));
        });
    }
}
