package org.tbk.tor.embedded;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tbk.tor.http.client.SimpleTorHttpClient5Builder;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies that Tor puts streams with different isolation keys (SOCKS credentials) on different circuits
 * ({@code IsolateSOCKSAuth}, enabled by default), reuses the circuit for the same key and switches circuits
 * on a new identity. The exit relay's IP address, as reported by check.torproject.org, identifies the circuit.
 */
class EmbeddedTorClientStreamIsolationIntegrationTest {

    private static final File WORKING_DIRECTORY = new File("build/tmp/embedded-tor-stream-isolation");

    private static final Pattern IP_PATTERN = Pattern.compile("\"IP\"\\s*:\\s*\"([^\"]+)\"");

    // tor rate-limits NEWNYM to once every 10 seconds
    private static final Duration NEW_IDENTITY_RATE_LIMIT = Duration.ofSeconds(11);

    private EmbeddedTorClient sut;

    @BeforeEach
    void setUp() {
        this.sut = EmbeddedTorClient.start(WORKING_DIRECTORY, List.of(), Duration.ofSeconds(120));
    }

    @AfterEach
    void tearDown() {
        this.sut.close();
    }

    /**
     * Returns the exit relay's IP address for the given isolation key, or empty if the request failed,
     * e.g. because an exit relay dropped the connection. Such transient failures are expected in the tor network.
     *
     * <p>A new client is used for every request: a pooled keep-alive connection would trivially keep its circuit.
     */
    private Optional<String> exitAddress(String isolationKey) {
        String body;
        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(sut, isolationKey)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setResponseTimeout(Timeout.ofSeconds(60))
                        .build())
                .build()) {
            body = client.execute(new HttpGet("https://check.torproject.org/api/ip"), new BasicHttpClientResponseHandler());
        } catch (IOException e) {
            return Optional.empty();
        }
        assertThat("request has been routed through tor: " + body, body.contains("\"IsTor\":true"), is(true));

        Matcher matcher = IP_PATTERN.matcher(body);
        if (!matcher.find()) {
            throw new IllegalStateException("No IP address in response: " + body);
        }
        return Optional.of(matcher.group(1));
    }

    @Test
    void itShouldReuseCircuitForSameIsolationKey() {
        // tor may move a stream to a new circuit, e.g. if the exit does not respond in time.
        // hence, several keys are tried: at least one must keep its circuit for consecutive requests.
        List<String> observed = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String identity = "stable-identity-" + i;
            Optional<String> first = exitAddress(identity);
            Optional<String> second = first.flatMap(it -> exitAddress(identity));
            if (first.isPresent() && first.equals(second)) {
                return;
            }
            observed.add(first.orElse("failed") + " -> " + second.orElse("failed"));
        }

        fail("same isolation key did not reuse its circuit (and exit): " + observed);
    }

    @Test
    void itShouldUseDifferentCircuitsForDifferentIsolationKeys() {
        // two circuits can pick the same exit relay by chance, hence several keys are compared
        List<String> exitAddresses = new ArrayList<>();
        for (int i = 0; i < 6 && exitAddresses.size() < 4; i++) {
            exitAddress("identity-" + i).ifPresent(exitAddresses::add);
        }

        assertThat("enough requests succeeded", exitAddresses.size(), is(greaterThanOrEqualTo(2)));
        assertThat("different isolation keys use different circuits (and most likely exits): " + exitAddresses,
                new HashSet<>(exitAddresses).size(), is(greaterThan(1)));
    }

    @Test
    void itShouldUseNewCircuitsAfterNewIdentity() throws InterruptedException {
        // only attempts where the key's circuit is stable before the new identity are conclusive.
        // a new circuit can pick the same exit relay by chance, hence several attempts are made.
        List<String> observed = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            if (i > 0) {
                Thread.sleep(NEW_IDENTITY_RATE_LIMIT.toMillis());
            }
            String identity = "renewed-identity-" + i;
            Optional<String> before = exitAddress(identity);
            Optional<String> stillBefore = before.flatMap(it -> exitAddress(identity));
            if (before.isEmpty() || !before.equals(stillBefore)) {
                observed.add("inconclusive: " + before.orElse("failed") + " -> " + stillBefore.orElse("failed"));
                continue;
            }

            sut.newIdentity();

            Optional<String> after = exitAddress(identity);
            if (after.isPresent() && !after.equals(before)) {
                return;
            }
            observed.add(before.get() + " -> new identity -> " + after.orElse("failed"));
        }

        fail("new identity did not result in a new circuit (and exit): " + observed);
    }

    @Test
    void itShouldPreserveInterruptStatusWhenRequestingNewIdentity() {
        Thread.currentThread().interrupt();
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class, sut::newIdentity);

            assertThat(e.getMessage(), is("Interrupted while requesting a new identity from Tor"));
            assertThat("interrupt status is preserved", Thread.currentThread().isInterrupted(), is(true));
        } finally {
            Thread.interrupted(); // clear the flag again for the following tests
        }

        // tor is still usable after the interrupted request
        sut.newIdentity();
    }

    @Test
    void itShouldFailToRequestNewIdentityIfTorIsNotRunning() {
        sut.close();

        assertThrows(IllegalStateException.class, sut::newIdentity);
    }
}
