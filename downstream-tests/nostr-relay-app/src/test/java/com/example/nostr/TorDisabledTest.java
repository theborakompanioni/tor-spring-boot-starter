package com.example.nostr;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;

import java.net.Proxy;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "org.tbk.tor.enabled=false",
        "app.relay.database=jdbc:sqlite::memory:"
})
class TorDisabledTest {

    @Test
    void itShouldBeAnOrdinaryRelay(@Autowired ApplicationContext context, @LocalServerPort int port) throws Exception {
        assertThat(List.of(context.getBeanDefinitionNames()), everyItem(not(startsWith("org.tbk.tor"))));
        assertThat(context.containsBean("torClient"), is(false));
        assertThat(context.containsBean("torHttpClient"), is(false));

        try (WebSocketClient relay = new WebSocketClient("http://localhost:" + port + "/relay", Proxy.NO_PROXY)) {
            NostrSession.itShouldAnswerRequestsAndAcceptEvents(relay);
        }
    }
}
