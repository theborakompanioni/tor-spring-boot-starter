package org.tbk.tor.embedded;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies that Tor puts streams with different SOCKS credentials on different circuits
 * ({@code IsolateSOCKSAuth}, enabled by default) and reuses the circuit for the same credentials.
 * The exit relay's IP address, as reported by check.torproject.org, identifies the circuit.
 */
class EmbeddedTorClientStreamIsolationIntegrationTest {

    private static final File WORKING_DIRECTORY = new File("build/tmp/embedded-tor-stream-isolation");

    private static final Pattern IP_PATTERN = Pattern.compile("\"IP\"\\s*:\\s*\"([^\"]+)\"");

    private EmbeddedTorClient sut;

    private Socks5HttpClient client;

    @BeforeEach
    void setUp() {
        this.sut = EmbeddedTorClient.start(WORKING_DIRECTORY, List.of(), Duration.ofSeconds(120));
        this.client = new Socks5HttpClient(sut.getSocksAddress());
    }

    @AfterEach
    void tearDown() {
        this.sut.close();
    }

    /**
     * Returns the exit relay's IP address for the given identity, or empty if the request failed,
     * e.g. because an exit relay dropped the connection. Such transient failures are expected in the tor network.
     */
    private Optional<String> exitAddress(String isolationKey) {
        String body;
        try {
            body = client.get(isolationKey, "unused", "check.torproject.org", "/api/ip");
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
    void itShouldReuseCircuitForSameCredentials() {
        // tor may move a stream to a new circuit, e.g. if the exit does not respond in time.
        // hence, several identities are tried: at least one must keep its circuit for consecutive requests.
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

        fail("same credentials did not reuse their circuit (and exit): " + observed);
    }

    @Test
    void itShouldUseDifferentCircuitsForDifferentCredentials() {
        // two circuits can pick the same exit relay by chance, hence several identities are compared
        List<String> exitAddresses = new ArrayList<>();
        for (int i = 0; i < 6 && exitAddresses.size() < 4; i++) {
            exitAddress("identity-" + i).ifPresent(exitAddresses::add);
        }

        assertThat("enough requests succeeded", exitAddresses.size(), is(greaterThanOrEqualTo(2)));
        assertThat("different credentials use different circuits (and most likely exits): " + exitAddresses,
                new HashSet<>(exitAddresses).size(), is(greaterThan(1)));
    }
}
