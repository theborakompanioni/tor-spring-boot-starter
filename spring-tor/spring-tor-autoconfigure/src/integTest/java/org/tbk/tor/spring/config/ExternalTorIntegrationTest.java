package org.tbk.tor.spring.config;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.RetryingTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.tbk.tor.ExternalTorClient;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs the application in "external" mode against a Tor instance in a container.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "server.port=13337",
        "management.endpoints.web.exposure.include=health,info",
        "management.endpoint.health.show-details=always",
        "org.tbk.tor.mode=external"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExternalTorIntegrationTest {

    private static final int SOCKS_PORT = 9050;

    // "onion.torproject.org" as onion. taken from https://onion.torproject.org/ on 2022-07-01
    private static final String ONION_URL = "http://xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.on" + "ion/";

    @Container
    private static final GenericContainer<?> TOR = new GenericContainer<>(new ImageFromDockerfile("tor-spring-boot-starter-test-tor", false)
            .withFileFromClasspath("Dockerfile", "docker/tor/Dockerfile")
            .withFileFromClasspath("torrc", "docker/tor/torrc"))
            .withExposedPorts(SOCKS_PORT)
            .waitingFor(Wait.forLogMessage(".*Bootstrapped 100%.*", 1).withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void torProperties(DynamicPropertyRegistry registry) {
        registry.add("org.tbk.tor.external.socks-host", TOR::getHost);
        registry.add("org.tbk.tor.external.socks-port", () -> TOR.getMappedPort(SOCKS_PORT));
    }

    // no component scan: it would find nested configurations of the auto-configurations in this package
    @SpringBootConfiguration
    @EnableAutoConfiguration
    public static class ExternalTorTestApplication {
    }

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private TorClient torClient;

    @Autowired
    @Qualifier("torHttpClient")
    private CloseableHttpClient torHttpClient;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void itShouldConnectToExternalTor() {
        assertThat(torClient, is(instanceOf(ExternalTorClient.class)));
        assertThat(torClient.getSocksAddress(), is(new InetSocketAddress(TOR.getHost(), TOR.getMappedPort(SOCKS_PORT))));
    }

    @Test
    void itShouldNotPublishApplicationAsOnionService() {
        assertThat(applicationContext.getBeansOfType(OnionServiceDefinition.class).values(), is(empty()));
    }

    // the real tor network sometimes drops a connection, e.g. at an exit relay: retry on network errors
    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void itShouldRouteTrafficThroughExternalTor() throws IOException {
        String body = torHttpClient.execute(new HttpGet("https://check.torproject.org/api/ip"), new BasicHttpClientResponseHandler());

        assertThat(body, containsString("\"IsTor\":true"));
    }

    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void itShouldReachOnionServicesThroughExternalTor() throws IOException {
        String body = torHttpClient.execute(new HttpGet(ONION_URL), new BasicHttpClientResponseHandler());

        assertThat(body, containsString("onion.torproject.org"));
    }

    @Test
    void itShouldAddExternalTorInformationToInfoEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("tor.mode").value("external"))
                .andExpect(jsonPath("tor.socksAddress").value(TOR.getHost() + ":" + TOR.getMappedPort(SOCKS_PORT)))
                .andExpect(jsonPath("tor.onionServices").isEmpty());
    }

    @Test
    void itShouldTellThatExternalTorIsAvailable() throws Exception {
        mockMvc.perform(get("/actuator/health/tor"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("status").value("UP"))
                .andExpect(jsonPath("details.mode").value("external"));
    }
}
