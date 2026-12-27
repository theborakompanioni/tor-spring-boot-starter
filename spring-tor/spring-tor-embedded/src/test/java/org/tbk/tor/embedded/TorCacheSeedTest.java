package org.tbk.tor.embedded;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TorCacheSeedTest {

    private static final String CONSENSUS = "cached-microdesc-consensus";

    @TempDir
    private Path directory;

    /**
     * Stands in for a tor that downloads the directory of the tor network.
     */
    private final class FakeDownload implements TorCacheSeed.Download {
        private final List<List<String>> foundInCache = new ArrayList<>();

        @Override
        public void into(Path torDirectory) throws IOException {
            Path cache = Files.createDirectories(torDirectory.resolve("cache"));
            foundInCache.add(list(cache));
            int number = foundInCache.size();

            write(cache.resolve("cached-certs"), "certs " + number);
            write(cache.resolve(CONSENSUS), "consensus " + number);
            write(cache.resolve("cached-microdescs.new"), "microdescs " + number);
            write(cache.resolve("other-file"), "not part of the directory");
            write(torDirectory.resolve("geoip"), "a large file");
        }

        int count() {
            return foundInCache.size();
        }
    }

    private final FakeDownload download = new FakeDownload();

    private Path seedDirectory() {
        return directory.resolve("seed");
    }

    private Path downloadDirectory() {
        return directory.resolve("download");
    }

    private Path workingDirectory(String name) {
        return directory.resolve(name);
    }

    private void seed(Path workingDirectory) {
        TorCacheSeed.seed(workingDirectory, seedDirectory(), downloadDirectory(), download);
    }

    private static void write(Path file, String content) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static List<String> list(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(it -> it.toFile().getName()).sorted().toList();
        }
    }

    private static void age(Path file, Duration age) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
    }

    @Test
    void itShouldPutTorsDirectoryFilesIntoANewWorkingDirectory() throws IOException {
        Path workingDirectory = workingDirectory("new");

        seed(workingDirectory);

        Path cache = workingDirectory.resolve("cache");
        assertThat(list(cache), contains("cached-certs", CONSENSUS, "cached-microdescs.new"));
        assertThat(read(cache.resolve("cached-certs")), is("certs 1"));
        assertThat(read(cache.resolve(CONSENSUS)), is("consensus 1"));
        assertThat(read(cache.resolve("cached-microdescs.new")), is("microdescs 1"));
        assertThat("nothing but the cache", list(workingDirectory), contains("cache"));
    }

    @Test
    void itShouldDownloadOnceForSeveralWorkingDirectories() throws IOException {
        seed(workingDirectory("a"));
        seed(workingDirectory("b"));
        seed(workingDirectory("a"));

        assertThat(download.count(), is(1));
        assertThat(read(workingDirectory("b").resolve("cache").resolve(CONSENSUS)), is("consensus 1"));
    }

    @Test
    void itShouldKeepNothingButTorsDirectoryFilesAsSeed() throws IOException {
        seed(workingDirectory("a"));

        assertThat(list(seedDirectory().resolve("cache")), contains("cached-certs", CONSENSUS, "cached-microdescs.new"));
    }

    @Test
    void itShouldUseASeedThatIsNotOlderThanAnHour() throws IOException {
        seed(workingDirectory("a"));
        age(seedDirectory().resolve("cache").resolve(CONSENSUS), Duration.ofMinutes(55));

        seed(workingDirectory("b"));

        assertThat(download.count(), is(1));
    }

    @Test
    void itShouldDownloadAgainIfTheSeedIsOlderThanAnHour() throws IOException {
        seed(workingDirectory("a"));
        age(seedDirectory().resolve("cache").resolve(CONSENSUS), Duration.ofMinutes(65));

        seed(workingDirectory("b"));

        assertThat(download.count(), is(2));
        assertThat("a tor that finds none of its directory files downloads them all",
                download.foundInCache.getLast(), contains("other-file"));
        assertThat(read(workingDirectory("b").resolve("cache").resolve(CONSENSUS)), is("consensus 2"));
    }

    @Test
    void itShouldDownloadAgainIfCopyingTheSeedWasInterrupted() throws IOException {
        // what a process leaves that is killed while it copies the consensus, the last file
        Path seed = Files.createDirectories(seedDirectory().resolve("cache"));
        write(seed.resolve("cached-certs"), "certs of the interrupted copy");
        write(seed.resolve(CONSENSUS + ".part"), "half a consen");

        seed(workingDirectory("a"));

        assertThat(download.count(), is(1));
        assertThat(list(seed), contains("cached-certs", CONSENSUS, "cached-microdescs.new"));
        assertThat(read(seed.resolve(CONSENSUS)), is("consensus 1"));
        assertThat(list(workingDirectory("a").resolve("cache")), contains("cached-certs", CONSENSUS, "cached-microdescs.new"));
    }

    @Test
    void itShouldReplaceTheDirectoryFilesOfAUsedWorkingDirectory() throws IOException {
        seed(workingDirectory("other"));
        Path cache = Files.createDirectories(workingDirectory("used").resolve("cache"));
        write(cache.resolve(CONSENSUS), "own consensus");
        write(cache.resolve("cached-microdescs"), "own microdescs");
        write(cache.resolve("cached-microdescs.new"), "own journal");
        Path data = Files.createDirectories(workingDirectory("used").resolve("data"));
        write(data.resolve("state"), "own state");

        seed(workingDirectory("used"));

        assertThat("no file of the own directory is left", list(cache), contains("cached-certs", CONSENSUS, "cached-microdescs.new"));
        assertThat(read(cache.resolve(CONSENSUS)), is("consensus 1"));
        assertThat(read(cache.resolve("cached-microdescs.new")), is("microdescs 1"));
        assertThat("everything else is untouched", read(data.resolve("state")), is("own state"));
    }

    @Test
    void itShouldFailIfTheDownloadLeavesNoConsensus() {
        TorCacheSeed.Download withoutConsensus = torDirectory -> {
            Path cache = Files.createDirectories(torDirectory.resolve("cache"));
            write(cache.resolve("cached-certs"), "certs");
        };

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> TorCacheSeed.seed(workingDirectory("a"), seedDirectory(), downloadDirectory(), withoutConsensus));

        assertThat(e.getMessage(), containsString(CONSENSUS));
        assertThat("no half seed is used later", Files.exists(seedDirectory().resolve("cache").resolve(CONSENSUS)), is(false));
    }

    @Test
    void itShouldFailWithTheCauseIfTheDownloadFails() {
        IllegalStateException failure = new IllegalStateException("Tor did not become ready within PT5M: bootstrapped 5%");

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> TorCacheSeed.seed(workingDirectory("a"), seedDirectory(), downloadDirectory(), _ -> {
                    throw failure;
                }));

        assertThat(e.getMessage(), containsString("Could not download the directory of the Tor network"));
        assertThat(e.getCause(), is(sameInstance(failure)));
    }
}
