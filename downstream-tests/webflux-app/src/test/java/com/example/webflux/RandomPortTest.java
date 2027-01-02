package com.example.webflux;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.embedded.EmbeddedTorClient;

import java.nio.file.Path;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * A test of an application that has not been told to use another Tor: it starts the embedded one.
 */
@Tag("tor")
@DirtiesContext // stops tor before its directory is deleted
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class RandomPortTest {

    @TempDir
    private static Path torDirectory;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("org.tbk.tor.working-directory", () -> torDirectory.toString());
    }

    @Test
    void itShouldStartWithoutBeingPublished(@Autowired ApplicationContext context, @LocalServerPort int port) {
        assertThat(context.getBeansOfType(EmbeddedTorClient.class), is(aMapWithSize(1)));
        assertThat(context.getBeansOfType(OnionServiceDefinition.class), is(anEmptyMap()));

        WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build()
                .get().uri("/").exchange().expectStatus().isOk();
    }
}
