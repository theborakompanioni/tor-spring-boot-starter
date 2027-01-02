package com.example.nostr;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;

import java.io.IOException;
import java.net.Proxy;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The application in its tests: no Tor is started.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "org.tbk.tor.mode=external",
        "app.relay.database=jdbc:sqlite::memory:"
})
class NostrRelayApplicationTest {

    private static final String LOGIN = "Basic " + HttpHeaders.encodeBasicAuth("alice", "wonderland", null);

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
    void itShouldUseTheRunningTor() {
        assertThat(context.getBean(TorClient.class), is(instanceOf(ExternalTorClient.class)));
        assertThat(context.getBeansOfType(OnionServiceDefinition.class), is(anEmptyMap()));
    }

    @Test
    void itShouldKeepTheGuestbookOfTheApplication() {
        client.get().uri("/guestbook").exchange().expectStatus().isUnauthorized();

        client.post().uri("/guestbook").header(HttpHeaders.AUTHORIZATION, LOGIN)
                .contentType(MediaType.TEXT_PLAIN).body("hello").exchange()
                .expectStatus().isOk();
        client.get().uri("/guestbook").header(HttpHeaders.AUTHORIZATION, LOGIN).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$[0]").isEqualTo("hello");
    }

    @Test
    void itShouldKeepTheWebSocketOfTheApplication() throws Exception {
        try (WebSocketClient echo = connect("/echo", HttpHeaders.AUTHORIZATION, LOGIN)) {
            echo.send("hi");
            echo.await("echo hi");
        }
        try (WebSocketClient echo = connect("/echo")) {
            IOException e = assertThrows(IOException.class, () -> echo.await(""));
            assertThat(e.getMessage(), is("Refused with status 401"));
        }
    }

    @Test
    void itShouldBeARelay() throws Exception {
        client.get().uri("/relay").header(HttpHeaders.ACCEPT, "application/nostr+json").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.name").isEqualTo("guestbook");

        try (WebSocketClient relay = connect("/relay")) {
            NostrSession.itShouldAnswerRequestsAndAcceptEvents(relay);
        }
    }

    private WebSocketClient connect(String path, String... headers) {
        return new WebSocketClient("http://localhost:" + port + path, Proxy.NO_PROXY, headers);
    }
}
