package com.example.webflux;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.reactive.context.ReactiveWebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * The application in its tests: no Tor is started, a socket pretends to be a running one.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "org.tbk.tor.mode=external")
class WebFluxApplicationTest {

    private static final ServerSocket TOR = listen();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("org.tbk.tor.external.socks-port", TOR::getLocalPort);
    }

    @AfterAll
    static void stopListening() throws IOException {
        TOR.close();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void itShouldStayAReactiveApplication() {
        assertThat(context, is(instanceOf(ReactiveWebServerApplicationContext.class)));
        client.get().uri("/").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("Hello from webflux");
    }

    @Test
    void itShouldTellThatTorIsAvailable() {
        client.get().uri("/actuator/health").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.components.tor.status").isEqualTo("UP")
                .jsonPath("$.components.onionService").doesNotExist();
        client.get().uri("/actuator/metrics/tor.available").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.measurements[0].value").isEqualTo(1.0);
    }

    @Test
    void itShouldTellHowTorIsUsed() {
        client.get().uri("/actuator/info").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tor.mode").isEqualTo("external")
                .jsonPath("$.tor.socksAddress").isEqualTo("127.0.0.1:" + TOR.getLocalPort())
                .jsonPath("$.tor.onionServices").isEmpty();
    }

    @Test
    void itShouldNotBePublished() {
        assertThat(context.getBeansOfType(OnionServiceDefinition.class), is(anEmptyMap()));
    }

    private static ServerSocket listen() {
        try {
            return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
