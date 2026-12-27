package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

class TorCacheSeedIntegrationTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    private static final BootstrapStallPolicy DEFAULT_POLICY =
            BootstrapStallPolicy.restartAfterNoProgress(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT);

    // tor reports 25% when it asks for the consensus and 75% when it has enough relay descriptors
    private static final int REQUESTING_DIRECTORY = 25;
    private static final int LOADED_DIRECTORY = 75;

    @Test
    @SuppressFBWarnings(value = "PATH_TRAVERSAL_IN", justification = "test directories are constant")
    void itShouldLetTorStartInANewWorkingDirectoryWithoutDownloadingTheDirectory() {
        File workingDirectory = TorCacheSeed.seed(new File("build/tmp/tor-cache-seed-test/new-" + System.nanoTime()));
        List<Integer> progress = new ArrayList<>();
        BootstrapStallPolicy recording = status -> {
            progress.add(status.progress());
            return DEFAULT_POLICY.decide(status);
        };

        try (EmbeddedTorClient client = EmbeddedTorClient.start(workingDirectory, List.of(), STARTUP_TIMEOUT, recording)) {
            assertThat(client.getSocksAddress(), is(notNullValue()));
        }

        assertThat("tor was observed while starting", progress, is(not(empty())));
        assertThat("neither the consensus nor relay descriptors were downloaded", progress,
                everyItem(either(lessThan(REQUESTING_DIRECTORY)).or(greaterThanOrEqualTo(LOADED_DIRECTORY))));
    }
}
