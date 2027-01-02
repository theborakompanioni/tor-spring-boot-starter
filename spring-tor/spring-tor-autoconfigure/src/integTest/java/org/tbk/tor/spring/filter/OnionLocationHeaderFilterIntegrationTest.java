package org.tbk.tor.spring.filter;

import com.google.common.collect.ImmutableMap;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.embedded.TorCacheSeed;

import java.io.File;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Slf4j
// the application is only published if it runs a web server
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.LOG_DEBUG, printOnlyOnFailure = false)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "server.port=13337",
        "org.tbk.tor.onion-location-header.allow-on-localhost-http=false"
})
class OnionLocationHeaderFilterIntegrationTest {

    // the default working directory, with the directory of the tor network: tor only has to connect
    @BeforeAll
    static void seedTorCache() {
        TorCacheSeed.seed(new File("tor-working-dir"));
    }

    @SpringBootApplication
    public static class OnionServiceTestApplication {

        public static void main(String[] args) {
            new SpringApplicationBuilder()
                    .sources(OnionServiceTestApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .run(args);
        }

        @RestController
        public static class HelloTestCtrl {
            @GetMapping(path = "/hello")
            public ResponseEntity<Object> hello() {
                Map<String, Object> result = ImmutableMap.<String, Object>builder()
                        .put("message", "hello world.")
                        .build();

                return ResponseEntity.ok(result);
            }
        }
    }

    @Autowired
    private MockMvc mockMvc;


    @Autowired
    private OnionServiceDefinition onionService;

    @Test
    void itShouldNotAddHeaderIfRequestIsNotSecure() throws Exception {
        mockMvc.perform(get("/hello"))
                .andExpect(header().doesNotExist("Onion-Location"))
                .andExpect(jsonPath("message").value("hello world."))
                .andExpect(status().isOk());
    }

    @Test
    void itShouldAddHeaderIfRequestIsSecure() throws Exception {
        String expectedHeaderValue = String.format("http://%s/hello", onionService.getOnionAddress().orElseThrow());

        mockMvc.perform(get("/hello").secure(true))
                .andExpect(header().string("Onion-Location", expectedHeaderValue))
                .andExpect(jsonPath("message").value("hello world."))
                .andExpect(status().isOk());
    }
}