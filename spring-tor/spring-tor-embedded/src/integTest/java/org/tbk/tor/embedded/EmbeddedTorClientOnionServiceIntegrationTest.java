package org.tbk.tor.embedded;

import com.sun.net.httpserver.HttpServer;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.BasicHttpClientResponseHandler;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.util.Timeout;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.tbk.tor.OnionServiceDefinition;
import org.tbk.tor.TorStartException;
import org.tbk.tor.http.client.SimpleTorHttpClient5Builder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbeddedTorClientOnionServiceIntegrationTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    private static final String ONION_PATTERN = "^[a-z2-7]{56}\\.onion$";

    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "test directories are constant")
    private static File workingDirectory(String name) {
        return TorCacheSeed.seed(new File("build/tmp/embedded-tor-onion-service/" + name));
    }

    private static OnionServiceDefinition onionService(File directory, int port) {
        return OnionServiceDefinition.builder()
                .directory(directory)
                .virtualPort(80)
                .host("127.0.0.1")
                .port(port)
                .build();
    }

    private static HttpServer startHttpServer(String body) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        return server;
    }

    private static String fetchViaTor(CloseableHttpClient client, String onionHost) throws IOException {
        return client.execute(new HttpGet("http://" + onionHost + "/"), new BasicHttpClientResponseHandler());
    }

    // the onion service may not be published yet. tor does not ask a directory for the same descriptor again within
    // 15 minutes, even if the service has published it meanwhile: once all responsible directories have been asked,
    // the service seems unreachable. a new identity purges this state (tor's SIGNAL NEWNYM, rate-limited to once
    // every 10 seconds, hence the poll interval).
    private static String fetchViaTorOrRenewIdentity(EmbeddedTorClient torClient, CloseableHttpClient client, String onionHost)
            throws IOException {
        try {
            return fetchViaTor(client, onionHost);
        } catch (IOException e) {
            torClient.newIdentity();
            throw e;
        }
    }

    @Test
    void itShouldPublishAndServeMultipleOnionServices() throws IOException {
        File workingDirectory = workingDirectory("multiple services"); // tor must cope with spaces
        HttpServer serverA = startHttpServer("service-a");
        HttpServer serverB = startHttpServer("service-b");

        OnionServiceDefinition onionServiceA = onionService(new File(workingDirectory, "service a"), serverA.getAddress().getPort());
        OnionServiceDefinition onionServiceB = onionService(new File(workingDirectory, "service b"), serverB.getAddress().getPort());

        try (EmbeddedTorClient torClient = EmbeddedTorClient.start(workingDirectory, List.of(onionServiceA, onionServiceB), STARTUP_TIMEOUT);
             CloseableHttpClient httpClient = SimpleTorHttpClient5Builder.tor(torClient)
                     .setDefaultRequestConfig(RequestConfig.custom()
                             .setResponseTimeout(Timeout.ofSeconds(30))
                             .build())
                     .build()) {

            String onionA = onionServiceA.getOnionAddress().orElseThrow();
            String onionB = onionServiceB.getOnionAddress().orElseThrow();
            assertThat(onionA, matchesPattern(ONION_PATTERN));
            assertThat(onionB, matchesPattern(ONION_PATTERN));
            assertThat("each onion service has its own onion address", onionA, is(not(onionB)));

            // publishing onion services takes a while. wait till tor has published them before requesting them:
            // a request before may make them seem unreachable for 15 minutes (see above)
            Awaitility.await()
                    .atMost(Duration.ofMinutes(3))
                    .pollInterval(Duration.ofSeconds(1))
                    .until(() -> torClient.isPublished(onionServiceA) && torClient.isPublished(onionServiceB));
            assertThat("not an onion service of this client", torClient.isPublished(otherOnionService(workingDirectory)), is(false));

            // other directories may receive the descriptors a moment later: poll till each one is reachable
            for (var expected : List.of(List.of(onionA, "service-a"), List.of(onionB, "service-b"))) {
                String body = Awaitility.await()
                        .atMost(Duration.ofMinutes(3))
                        .pollInterval(Duration.ofSeconds(11))
                        .ignoreExceptions()
                        .until(() -> fetchViaTorOrRenewIdentity(torClient, httpClient, expected.get(0)), Objects::nonNull);

                assertThat(body, is(expected.get(1)));
            }

            torClient.close();
            assertThat("not published by a closed client", torClient.isPublished(onionServiceA), is(false));
        } finally {
            serverA.stop(0);
            serverB.stop(0);
        }
    }

    @Test
    void itShouldStartTorAgainAndPublishAgainIfTorDied() throws IOException {
        File workingDirectory = workingDirectory("died");
        HttpServer server = startHttpServer("still here");
        OnionServiceDefinition onionService = onionService(new File(workingDirectory, "service"), server.getAddress().getPort());

        try (EmbeddedTorClient torClient = EmbeddedTorClient.start(workingDirectory, List.of(onionService), STARTUP_TIMEOUT);
             CloseableHttpClient httpClient = SimpleTorHttpClient5Builder.tor(torClient).build()) {
            Awaitility.await()
                    .atMost(Duration.ofMinutes(3))
                    .pollInterval(Duration.ofMillis(200))
                    .until(() -> torClient.isPublished(onionService));

            String onion = onionService.getOnionAddress().orElseThrow();
            InetSocketAddress socksAddress = torClient.getSocksAddress();
            TorProcess.of(workingDirectory).destroyForcibly();

            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(100))
                    .untilAsserted(() -> {
                        assertThat(torClient.isPublished(onionService), is(false));
                        IllegalStateException e = assertThrows(IllegalStateException.class, torClient::getSocksAddress);
                        assertThat(e.getMessage(), containsString("not available"));
                    });
            assertThrows(ConnectException.class, () -> fetchViaTor(httpClient, onion));

            Awaitility.await()
                    .atMost(Duration.ofMinutes(3))
                    .pollInterval(Duration.ofMillis(50))
                    .ignoreExceptions()
                    .until(torClient::getSocksAddress, Objects::nonNull);
            // publishing takes seconds: what the previous tor has published does not count
            assertThat(torClient.isPublished(onionService), is(false));

            Awaitility.await()
                    .atMost(Duration.ofMinutes(4))
                    .pollInterval(Duration.ofMillis(200))
                    .until(() -> torClient.isPublished(onionService));

            assertThat(onionService.getOnionAddress().orElseThrow(), is(onion));
            assertThat(torClient.getSocksAddress(), is(socksAddress));
            String body = Awaitility.await()
                    .atMost(Duration.ofMinutes(3))
                    .pollInterval(Duration.ofSeconds(11))
                    .ignoreExceptions()
                    .until(() -> fetchViaTorOrRenewIdentity(torClient, httpClient, onion), Objects::nonNull);
            assertThat("with the client from before", body, is("still here"));
        } finally {
            server.stop(0);
        }
    }

    private static OnionServiceDefinition otherOnionService(File workingDirectory) throws IOException {
        Path directory = workingDirectory.toPath().resolve("other_service");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("hostname"), "a".repeat(56) + ".onion\n", StandardCharsets.UTF_8);
        return onionService(directory.toFile(), 80);
    }

    @Test
    void itShouldReuseExistingOnionServiceKey() throws IOException {
        File workingDirectory = workingDirectory("existing-key");
        Path onionServiceDirectory = workingDirectory.toPath().resolve("existing_service");

        // tor refuses onion service directories that are accessible by others
        Files.createDirectories(onionServiceDirectory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        Files.setPosixFilePermissions(onionServiceDirectory, PosixFilePermissions.fromString("rwx------"));
        Files.deleteIfExists(onionServiceDirectory.resolve("hostname"));
        for (String keyFile : List.of("hs_ed25519_secret_key", "hs_ed25519_public_key")) {
            Files.write(onionServiceDirectory.resolve(keyFile), fixture(keyFile));
            Files.setPosixFilePermissions(onionServiceDirectory.resolve(keyFile), PosixFilePermissions.fromString("rw-------"));
        }

        String expectedHostname = new String(fixture("hostname"), StandardCharsets.UTF_8).trim();

        OnionServiceDefinition onionService = onionService(onionServiceDirectory.toFile(), 21021);
        try (EmbeddedTorClient _ = EmbeddedTorClient.start(workingDirectory, List.of(onionService), STARTUP_TIMEOUT)) {
            assertThat("onion address is derived from the existing key",
                    onionService.getOnionAddress().orElseThrow(), is(expectedHostname));
        }
    }

    @Test
    void itShouldFailIfOnionServiceCannotBeCreatedAndReleaseWorkingDirectory() throws IOException {
        File workingDirectory = workingDirectory("invalid-directory");
        Path notADirectory = workingDirectory.toPath().resolve("not_a_directory");
        Files.createDirectories(workingDirectory.toPath());
        Files.writeString(notADirectory, "this is a file, not a directory");

        List<OnionServiceDefinition> onionServices = List.of(onionService(notADirectory.toFile(), 21022));

        TorStartException e = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(workingDirectory, onionServices, STARTUP_TIMEOUT));
        assertThat("tells what tor complains about", e.getMessage(), startsWith("Could not start Tor: Invalid config file: "));

        // the working directory has been released: a second attempt fails for the same reason, not as "already running"
        TorStartException retry = assertThrows(TorStartException.class,
                () -> EmbeddedTorClient.start(workingDirectory, onionServices, STARTUP_TIMEOUT));
        assertThat(retry.getMessage(), containsString("Could not start Tor"));
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream in = EmbeddedTorClientOnionServiceIntegrationTest.class.getResourceAsStream("onion-service-fixture/" + name)) {
            return Objects.requireNonNull(in, "missing fixture " + name).readAllBytes();
        }
    }
}
