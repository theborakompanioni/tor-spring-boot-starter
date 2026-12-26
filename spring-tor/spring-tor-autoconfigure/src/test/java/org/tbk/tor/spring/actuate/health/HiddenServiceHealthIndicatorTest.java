package org.tbk.tor.spring.actuate.health;

import org.apache.http.HttpVersion;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.message.BasicStatusLine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.tbk.tor.hs.HiddenServiceDefinition;
import org.tbk.tor.spring.config.TorAutoConfigProperties.HealthCheckProperties;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HiddenServiceHealthIndicatorTest {

    private static final HealthCheckProperties HEALTH_CHECK_PROPERTIES = new HealthCheckProperties(Duration.ofSeconds(5), "/health");

    @TempDir
    Path hiddenServiceDirectory;

    private CloseableHttpClient torHttpClient;

    private HiddenServiceDefinition hiddenService;

    @BeforeEach
    void setUp() {
        this.torHttpClient = mock(CloseableHttpClient.class);
        this.hiddenService = HiddenServiceDefinition.builder()
                .name("test")
                .directory(hiddenServiceDirectory.toFile())
                .virtualPort(80)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    private Health health() {
        return new HiddenServiceHealthIndicator(HEALTH_CHECK_PROPERTIES, hiddenService, torHttpClient).health();
    }

    private void writeHostname() throws IOException {
        Files.writeString(hiddenServiceDirectory.resolve("hostname"), "test.onion\n", StandardCharsets.UTF_8);
    }

    @Test
    void itShouldBeUnknownIfVirtualHostCannotBeRead() {
        Health health = health();

        assertThat(health.getStatus(), is(Status.UNKNOWN));
        assertThat(health.getDetails().get("virtual_host"), is("unknown"));
        verifyNoInteractions(torHttpClient);
    }

    @Test
    void itShouldBeUpIfHiddenServiceResponds() throws IOException {
        writeHostname();
        CloseableHttpResponse response = mock(CloseableHttpResponse.class);
        when(response.getStatusLine()).thenReturn(new BasicStatusLine(HttpVersion.HTTP_1_1, 200, "OK"));
        when(torHttpClient.execute(any(HttpUriRequest.class))).thenReturn(response);

        Health health = health();

        assertThat(health.getStatus(), is(Status.UP));
        assertThat(health.getDetails().get("status_code"), is(200));
        assertThat(health.getDetails().get("virtual_host"), is("test.onion"));

        ArgumentCaptor<HttpUriRequest> request = ArgumentCaptor.forClass(HttpUriRequest.class);
        verify(torHttpClient).execute(request.capture());
        assertThat(request.getValue(), is(instanceOf(HttpGet.class)));
        assertThat(request.getValue().getURI().toString(), is("http://test.onion:80/health"));
        verify(response).close();
    }

    @Test
    void itShouldBeDownIfHiddenServiceIsUnreachable() throws IOException {
        writeHostname();
        when(torHttpClient.execute(any(HttpUriRequest.class))).thenThrow(new SocketTimeoutException("timeout"));

        Health health = health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().get("error"), is(notNullValue()));
    }

    @Test
    void itShouldBeDownWithoutRequestIfNotPublishedYet() throws IOException {
        writeHostname();

        Health health = new HiddenServiceHealthIndicator(HEALTH_CHECK_PROPERTIES, hiddenService, torHttpClient, _ -> false).health();

        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().get("published"), is(false));
        assertThat(health.getDetails().get("virtual_host"), is("test.onion"));
        // a request before it is published can make the service seem unreachable for up to 15 minutes
        verifyNoInteractions(torHttpClient);
    }

    @Test
    void itShouldRequestOnceItIsPublished() throws IOException {
        writeHostname();
        when(torHttpClient.execute(any(HttpUriRequest.class))).thenThrow(new SocketTimeoutException("timeout"));
        AtomicBoolean published = new AtomicBoolean();
        HiddenServiceHealthIndicator indicator = new HiddenServiceHealthIndicator(HEALTH_CHECK_PROPERTIES, hiddenService,
                torHttpClient, _ -> published.get());

        indicator.health();
        verifyNoInteractions(torHttpClient);

        published.set(true);
        indicator.health();
        verify(torHttpClient).execute(any(HttpUriRequest.class));
    }

    @Test
    void itShouldBeUnknownOnUnexpectedErrors() throws IOException {
        writeHostname();
        when(torHttpClient.execute(any(HttpUriRequest.class))).thenThrow(new IllegalStateException("unexpected"));

        Health health = health();

        assertThat(health.getStatus(), is(Status.UNKNOWN));
        assertThat(health.getDetails().get("name"), is("test"));
    }
}
