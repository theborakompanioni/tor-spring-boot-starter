package org.tbk.tor.embedded;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.RetryingTest;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorStartException;
import org.tbk.tor.http.client.SimpleTorHttpClient5Builder;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbeddedTorClientIntegrationTest {

    // "onion.torproject.org" as onion. taken from https://onion.torproject.org/ on 2022-07-01
    private static final URI ONION_URL = URI.create("http://xao2lxsmia2edq2n5zxg6uahx6xox2t7bfjw6b5vdzsxi7ezmqob6qid.on" + "ion/");

    private static final URI CHECK_TOR_API_URL = URI.create("https://check.torproject.org/api/ip");

    private static final File WORKING_DIRECTORY = new File("build/tmp/embedded-tor-working-dir");

    private final OnionServiceDefinition onionService = OnionServiceDefinition.builder()
            .directory(new File(WORKING_DIRECTORY, "test_onion_service"))
            .virtualPort(80)
            .host("127.0.0.1")
            .port(21011)
            .build();

    private EmbeddedTorClient sut;

    @BeforeEach
    void setUp() {
        this.sut = EmbeddedTorClient.start(TorCacheSeed.seed(WORKING_DIRECTORY), List.of(onionService), Duration.ofSeconds(120));
    }

    @AfterEach
    void tearDown() {
        this.sut.close();
    }

    @Test
    void itShouldProvideSocksAddressOnLoopback() {
        InetSocketAddress socksAddress = sut.getSocksAddress();

        assertThat(socksAddress.getAddress().isLoopbackAddress(), is(true));
        assertThat(socksAddress.getPort(), is(greaterThan(0)));
    }

    @Test
    void itShouldLetTorChooseAFreeSocksPort() {
        // a fixed port (kmp-tor defaults to 9050) fails to bind if another tor, e.g. of a test running
        // in parallel, takes it between kmp-tor's availability check and tor binding the port
        assertThat(sut.getSocksAddress().getPort(), is(not(9050)));
    }

    // the real tor network sometimes drops a connection, e.g. at an exit relay: retry on network errors
    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void itShouldRouteTrafficThroughTor() throws IOException {
        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(sut).build()) {
            String body = client.execute(new HttpGet(CHECK_TOR_API_URL), new BasicHttpClientResponseHandler());
            assertThat(body, containsString("\"IsTor\":true"));
        }
    }

    @RetryingTest(maxAttempts = 3, onExceptions = IOException.class)
    void itShouldReachOnionServices() throws IOException {
        try (CloseableHttpClient client = SimpleTorHttpClient5Builder.tor(sut).build()) {
            String body = client.execute(new HttpGet(ONION_URL), new BasicHttpClientResponseHandler());
            assertThat(body, containsString("onion.torproject.org"));
        }
    }

    @Test
    void itShouldRejectSecondClientInSameWorkingDirectory() {
        List<OnionServiceDefinition> onionServices = List.of(onionService);
        Duration timeout = Duration.ofSeconds(1);

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(WORKING_DIRECTORY, onionServices, timeout));

        assertThat(e.getMessage(), containsString("already running"));
    }

    @Test
    void itShouldRejectOtherOnionServicesInSameWorkingDirectory() {
        sut.close();

        List<OnionServiceDefinition> otherOnionServices = List.of();
        Duration timeout = Duration.ofSeconds(1);

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(WORKING_DIRECTORY, otherOnionServices, timeout));

        assertThat(e.getMessage(), containsString("other onion services"));
        assertThat(e.getAction(), containsString("Use another working directory"));
    }

    @Test
    void itShouldPublishOnionService() {
        String onionAddress = onionService.getOnionAddress()
                .orElseThrow(() -> new IllegalStateException("hostname file has not been written"));

        // v3 onion addresses consist of 56 base32 characters
        assertThat(onionAddress, matchesPattern("^[a-z2-7]{56}\\.onion$"));
    }
}
