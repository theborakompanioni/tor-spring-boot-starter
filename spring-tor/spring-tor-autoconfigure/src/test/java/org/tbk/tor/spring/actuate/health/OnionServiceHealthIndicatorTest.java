package org.tbk.tor.spring.actuate.health;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

@ExtendWith(OutputCaptureExtension.class)
class OnionServiceHealthIndicatorTest {

    private static final Status STARTING = new Status("STARTING");

    @TempDir
    Path onionServiceDirectory;

    private final AtomicLong nanoTime = new AtomicLong(Long.MAX_VALUE - 1); // may overflow like System.nanoTime()

    private final AtomicBoolean published = new AtomicBoolean();

    private OnionServiceDefinition onionService;

    @BeforeEach
    void setUp() throws IOException {
        this.onionService = onionService(80);
        Files.writeString(onionServiceDirectory.resolve("hostname"), "test.onion\n", StandardCharsets.UTF_8);
    }

    private OnionServiceDefinition onionService(int virtualPort) {
        return OnionServiceDefinition.builder()
                .name("test")
                .directory(onionServiceDirectory.toFile())
                .virtualPort(virtualPort)
                .host("127.0.0.1")
                .port(8080)
                .build();
    }

    private OnionServiceHealthIndicator observable() {
        return new OnionServiceHealthIndicator(onionService, _ -> published.get(), nanoTime::get);
    }

    private OnionServiceHealthIndicator notObservable() {
        return new OnionServiceHealthIndicator(onionService, null);
    }

    private void pass(Duration duration) {
        nanoTime.addAndGet(duration.toNanos());
    }

    @Test
    void itShouldBeStartingUntilItIsPublished() {
        OnionServiceHealthIndicator indicator = observable();

        pass(Duration.ofMinutes(5).minusSeconds(1));
        Health starting = indicator.health();
        assertThat(starting.getStatus(), is(STARTING));
        assertThat(starting.getDetails(), is(Map.of("name", "test", "url", "http://test.onion", "published", false)));

        published.set(true);
        Health up = indicator.health();
        assertThat(up.getStatus(), is(Status.UP));
        assertThat(up.getDetails(), is(Map.of("name", "test", "url", "http://test.onion", "published", true)));
    }

    @Test
    void itShouldBeDownIfItIsNotPublishedInTime() {
        OnionServiceHealthIndicator indicator = observable();

        pass(Duration.ofMinutes(5));
        Health health = indicator.health();
        assertThat(health.getStatus(), is(Status.DOWN));
        assertThat(health.getDetails().get("published"), is(false));

        published.set(true);
        assertThat("published late", indicator.health().getStatus(), is(Status.UP));
    }

    @Test
    void itShouldBeDownIfItIsNotPublishedAnymore() {
        OnionServiceHealthIndicator indicator = observable();
        published.set(true);
        indicator.health();

        // e.g. tor died
        published.set(false);

        assertThat("not starting again", indicator.health().getStatus(), is(Status.DOWN));
    }

    @Test
    void itShouldBeUnknownIfPublicationCannotBeObserved() {
        Health health = notObservable().health();

        assertThat(health.getStatus(), is(Status.UNKNOWN));
        assertThat(health.getDetails(), is(Map.of("name", "test", "url", "http://test.onion")));
    }

    @Test
    void itShouldOmitTheUrlIfOnionAddressIsUnknown() throws IOException {
        Files.delete(onionServiceDirectory.resolve("hostname"));

        Health health = notObservable().health();

        assertThat(health.getStatus(), is(Status.UNKNOWN));
        assertThat(health.getDetails(), is(Map.of("name", "test")));
    }

    @Test
    void itShouldContainPortInUrlIfItIsNotTheDefault() {
        this.onionService = onionService(8080);

        assertThat(notObservable().health().getDetails().get("url"), is("http://test.onion:8080"));
    }

    @Test
    void itShouldLogStatusChangesOnce(CapturedOutput output) {
        OnionServiceHealthIndicator indicator = observable();
        indicator.health(); // starting

        published.set(true);
        indicator.health();
        assertThat("nothing to worry about", output.getAll(), is(emptyString()));

        published.set(false);
        indicator.health();
        indicator.health();
        published.set(true);
        indicator.health();
        indicator.health();

        assertThat(output.getAll().lines().toList(), contains(
                allOf(containsString("WARN"), containsString("Onion service test is DOWN")),
                allOf(containsString("INFO"), containsString("Onion service test is UP"))
        ));
    }
}
