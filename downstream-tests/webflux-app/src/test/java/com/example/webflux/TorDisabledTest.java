package com.example.webflux;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "org.tbk.tor.enabled=false")
class TorDisabledTest {

    @Test
    void itShouldBeAnOrdinaryApplication(@Autowired ApplicationContext context, @LocalServerPort int port) {
        assertThat(List.of(context.getBeanDefinitionNames()), everyItem(not(startsWith("org.tbk.tor"))));
        assertThat(context.containsBean("torClient"), is(false));
        assertThat(context.containsBean("torHttpClient"), is(false));

        WebTestClient client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        client.get().uri("/").exchange().expectStatus().isOk();
        client.get().uri("/actuator/health").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.components.tor").doesNotExist();
    }
}
