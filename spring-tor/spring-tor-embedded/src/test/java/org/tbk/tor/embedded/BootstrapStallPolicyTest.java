package org.tbk.tor.embedded;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.tbk.tor.embedded.BootstrapStallPolicy.Action;

import java.time.Duration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BootstrapStallPolicyTest {

    private static BootstrapStatus status(int progress, Duration sinceLastProgress) {
        return new BootstrapStatus(progress, sinceLastProgress, sinceLastProgress.plusSeconds(10), 0, Duration.ofMinutes(30));
    }

    @Test
    void itShouldDefaultToAStallTimeoutOf20Seconds() {
        assertThat(BootstrapStallPolicy.DEFAULT_STALL_TIMEOUT, is(Duration.ofSeconds(20)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5, 14, 29, 40, 45, 56, 80, 95})
    void itShouldRestartOnceThereIsNoProgressForTheTimeout(int progress) {
        BootstrapStallPolicy policy = BootstrapStallPolicy.restartAfterNoProgress(Duration.ofSeconds(60));

        assertThat(policy.decide(status(progress, Duration.ofMillis(59_900))), is(Action.WAIT));
        assertThat(policy.decide(status(progress, Duration.ofSeconds(60))), is(Action.RESTART));
    }

    @ParameterizedTest
    @ValueSource(ints = {30, 39})
    void itShouldNotRestartWhileTorDownloadsTheConsensus(int progress) {
        BootstrapStallPolicy policy = BootstrapStallPolicy.restartAfterNoProgress(Duration.ofSeconds(60));

        assertThat(policy.decide(status(progress, Duration.ofMinutes(10))), is(Action.WAIT));
    }

    @Test
    void itShouldUseTheGivenTimeout() {
        BootstrapStallPolicy policy = BootstrapStallPolicy.restartAfterNoProgress(Duration.ofSeconds(20));

        assertThat(policy.decide(status(56, Duration.ofSeconds(19))), is(Action.WAIT));
        assertThat(policy.decide(status(56, Duration.ofSeconds(20))), is(Action.RESTART));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-5S"})
    void itShouldRejectNonPositiveTimeout(Duration timeout) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BootstrapStallPolicy.restartAfterNoProgress(timeout));

        assertThat(e.getMessage(), containsString("must be positive"));
    }

    @Test
    void itShouldRejectMissingTimeout() {
        assertThrows(NullPointerException.class, () -> BootstrapStallPolicy.restartAfterNoProgress(null));
    }

    @Test
    void itShouldNeverRestart() {
        BootstrapStallPolicy policy = BootstrapStallPolicy.neverRestart();

        assertThat(policy.decide(status(5, Duration.ofMinutes(10))), is(Action.WAIT));
    }

    @ParameterizedTest
    @CsvSource({"29, false", "30, true", "39, true", "40, false"})
    void itShouldTellWhetherTorDownloadsTheConsensus(int progress, boolean expected) {
        assertThat(status(progress, Duration.ZERO).isDownloadingConsensus(), is(expected));
    }

    @Test
    void itShouldRejectStatusWithoutDurations() {
        assertThrows(NullPointerException.class, () -> new BootstrapStatus(5, null, Duration.ZERO, 0, Duration.ZERO));
        assertThrows(NullPointerException.class, () -> new BootstrapStatus(5, Duration.ZERO, null, 0, Duration.ZERO));
        assertThrows(NullPointerException.class, () -> new BootstrapStatus(5, Duration.ZERO, Duration.ZERO, 0, null));
    }
}
