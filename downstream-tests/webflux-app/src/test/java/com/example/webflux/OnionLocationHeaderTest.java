package com.example.webflux;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The application behind a reverse proxy, published by a Tor that is run separately. No Tor is started.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "org.tbk.tor.mode=external",
        "server.forward-headers-strategy=framework"
})
class OnionLocationHeaderTest {

    @TempDir
    private static Path directory;

    @TestConfiguration
    static class OnionServiceConfiguration {
        @Bean
        OnionServiceDefinition onionService() throws IOException {
            Files.writeString(directory.resolve("hostname"), "test.onion\n");
            return OnionServiceDefinition.builder()
                    .directory(directory.toFile())
                    .virtualPort(80)
                    .host("127.0.0.1")
                    .port(8080)
                    .build();
        }
    }

    @LocalServerPort
    private int port;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void itShouldTellVisitorsOfTheHttpsSiteAboutTheOnionService() {
        client.get().uri("/")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "www.example.com")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Onion-Location", "http://test.onion/")
                .expectBody(String.class).isEqualTo("Hello from webflux");
    }

    @Test
    void itShouldNotTellVisitorsOfTheHttpSite() {
        client.get().uri("/").exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("Onion-Location");
    }

    @Test
    void itShouldNotTellVisitorsOfTheOnionService() {
        client.get().uri("/")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "test.onion")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("Onion-Location");
    }
}
