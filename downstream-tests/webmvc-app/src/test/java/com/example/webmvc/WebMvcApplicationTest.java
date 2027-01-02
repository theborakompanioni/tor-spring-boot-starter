package com.example.webmvc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * The application in its tests: no Tor is started, and none is running.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "org.tbk.tor.mode=external",
        "org.tbk.tor.external.socks-port=1" // nobody listens there
})
class WebMvcApplicationTest {

    private static final HttpServer IP_SERVICE = startIpService();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ip-service", () -> "http://127.0.0.1:" + IP_SERVICE.getAddress().getPort());
    }

    @AfterAll
    static void stopIpService() {
        IP_SERVICE.stop(0);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    private RestTestClient client;

    @BeforeEach
    void setUp() {
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void itShouldServeItsPages() {
        client.get().uri("/").exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("Onion-Location")
                .expectBody(String.class).isEqualTo("Hello from webmvc");
    }

    @Test
    void itShouldOnlySendTheRequestsOfTheTorClientThroughTor() {
        client.get().uri("/ip/direct").exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("203.0.113.1");

        // tor is not available: the request must not take another way
        client.get().uri("/ip/tor").exchange().expectStatus().is5xxServerError();
    }

    @Test
    void itShouldKeepTheLoginOfTheApplication() {
        assertThat(context.getBeansOfType(SecurityFilterChain.class), is(aMapWithSize(1)));
        client.get().uri("/actuator/info").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void itShouldTellThatTorIsNotAvailable() {
        actuator("health").expectStatus().isEqualTo(503)
                .expectBody()
                .jsonPath("$.components.tor.status").isEqualTo("DOWN")
                .jsonPath("$.components.onionService").doesNotExist();
        actuator("metrics/tor.available").expectStatus().isOk()
                .expectBody().jsonPath("$.measurements[0].value").isEqualTo(0.0);
    }

    @Test
    void itShouldTellHowTorIsUsed() {
        actuator("info").expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tor.mode").isEqualTo("external")
                .jsonPath("$.tor.socksAddress").isEqualTo("127.0.0.1:1")
                .jsonPath("$.tor.onionServices").isEmpty();
    }

    @Test
    void itShouldNotBePublished() {
        assertThat(context.getBeansOfType(OnionServiceDefinition.class), is(anEmptyMap()));
    }

    private RestTestClient.ResponseSpec actuator(String endpoint) {
        return client.get().uri("/actuator/" + endpoint)
                .headers(headers -> headers.setBasicAuth("alice", "wonderland"))
                .exchange();
    }

    private static HttpServer startIpService() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = "203.0.113.1".getBytes();
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
