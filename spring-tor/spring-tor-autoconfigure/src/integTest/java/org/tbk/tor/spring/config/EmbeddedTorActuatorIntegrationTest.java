package org.tbk.tor.spring.config;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.tbk.tor.embedded.TorCacheSeed;

import java.io.File;
import java.time.Duration;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests what an application tells about its embedded Tor, from the start until Tor dies.
 */
// the application is only published if it runs a web server
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=13337",
        "management.endpoint.health.show-details=always",
        "management.endpoints.web.exposure.include=health,info,metrics"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmbeddedTorActuatorIntegrationTest {

    private static final String ONION_URL_PATTERN = "^http://[a-z2-7]{56}\\.onion$";

    // no component scan: it would find nested configurations of the auto-configurations in this package
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Application {
    }

    // the default working directory, with the directory of the tor network: tor only has to connect
    @BeforeAll
    static void seedTorCache() {
        TorCacheSeed.seed(new File("tor-working-dir"));
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void itShouldTellWhetherTorWorksAndTheApplicationIsPublished() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("status").value("UP"))
                .andExpect(jsonPath("components.tor.status").value("UP"))
                .andExpect(jsonPath("components.tor.details.mode").value("embedded"))
                // usually it takes a few seconds until it is published
                .andExpect(jsonPath("components.onionService.status").value(either(is("STARTING")).or(is("UP"))))
                .andExpect(jsonPath("components.onionService.details.name").value("spring_boot_app"))
                .andExpect(jsonPath("components.onionService.details.url").value(matchesPattern(ONION_URL_PATTERN)));

        Awaitility.await()
                .atMost(Duration.ofMinutes(3))
                .pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> mockMvc.perform(get("/actuator/health/onionService"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("status").value("UP"))
                        .andExpect(jsonPath("details.published").value(true)));

        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("tor.mode").value("embedded"))
                .andExpect(jsonPath("tor.socksAddress").value(matchesPattern("^127\\.0\\.0\\.1:\\d+$")))
                .andExpect(jsonPath("tor.onionServices", hasSize(1)))
                .andExpect(jsonPath("tor.onionServices[0].name").value("spring_boot_app"))
                .andExpect(jsonPath("tor.onionServices[0].url").value(matchesPattern(ONION_URL_PATTERN)))
                .andExpect(jsonPath("tor.onionServices[0].published").value(true));
        expectMetric("tor.available", 1.0);
        expectMetric("tor.onion.service.published", 1.0);

        // tor is the only child process
        ProcessHandle.current().children().forEach(ProcessHandle::destroyForcibly);

        Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> mockMvc.perform(get("/actuator/health"))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("components.tor.status").value("DOWN"))
                        .andExpect(jsonPath("components.tor.details.error").exists())
                        .andExpect(jsonPath("components.onionService.status").value("DOWN"))
                        .andExpect(jsonPath("components.onionService.details.published").value(false)));
        expectMetric("tor.available", 0.0);
        expectMetric("tor.onion.service.published", 0.0);
    }

    private void expectMetric(String name, double value) throws Exception {
        mockMvc.perform(get("/actuator/metrics/" + name))
                .andExpect(status().isOk())
                .andExpect(jsonPath("measurements[0].value").value(value));
    }
}
