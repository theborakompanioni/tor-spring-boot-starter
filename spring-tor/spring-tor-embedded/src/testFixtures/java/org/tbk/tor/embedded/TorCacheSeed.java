package org.tbk.tor.embedded;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/**
 * Lets tests start Tor without downloading the directory of the Tor network each time.
 *
 * <p>A Tor that starts in an empty working directory downloads the list of all relays (the consensus) and their
 * descriptors, about 8 MB. Tests start Tor in about two dozen working directories: each download takes seconds, burdens
 * the Tor network and is the part of a start that gets stuck on some networks. Tor keeps what it downloaded in the
 * {@code cache} directory of its working directory, apart from its keys and state. This class downloads the
 * directory once, with a Tor in a directory of its own, and copies these files into the working directories of
 * tests: a Tor that finds them only connects to the network.
 *
 * <p>The download is the one start without these files: it is shared by the tests of all modules, also if they
 * run in several processes at the same time, and repeated once it is older than an hour.
 */
@Slf4j
public final class TorCacheSeed {

    /**
     * The directory shared by all modules, set by the build. Without it (e.g. in an IDE) each module has its own.
     */
    private static final String SEED_DIRECTORY_PROPERTY = "org.tbk.tor.test.cache-seed";

    private static final String DEFAULT_SEED_DIRECTORY = "build/tmp/tor-cache-seed";

    // not shared: kmp-tor runs all tors of a process with the binaries it puts into the first working directory used
    private static final String DOWNLOAD_DIRECTORY = "build/tmp/tor-cache-seed-download";

    // tor considers a consensus fresh for an hour and uses it for longer: an older one costs time, not correctness
    private static final Duration MAX_AGE = Duration.ofHours(1);

    private static final String CACHE_DIRECTORY = "cache";

    private static final String DIRECTORY_FILE_PREFIX = "cached-";

    // the file a set of directory files is judged by: present means complete, its time is the age of all
    private static final String CONSENSUS = "cached-microdesc-consensus";

    // still one of the directory files by its name: removed with them
    private static final String INCOMPLETE_SUFFIX = ".part";

    // the download is the only start exposed to a stalling network: it gets more time and more attempts than
    // the defaults give, as every test that starts tor depends on it
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofMinutes(5);

    private static final BootstrapStallPolicy DOWNLOAD_STALL_POLICY = BootstrapStallPolicy.restartAfterNoProgress(Duration.ofSeconds(20));

    /**
     * Downloads the directory of the Tor network into the {@code cache} directory of the given directory.
     */
    @FunctionalInterface
    interface Download {
        void into(Path torDirectory) throws IOException;
    }

    private TorCacheSeed() {
        throw new UnsupportedOperationException();
    }

    /**
     * Puts the directory of the Tor network into a working directory, in place of what Tor has downloaded there.
     * To be called before Tor is started there, never while it runs.
     *
     * @param workingDirectory the working directory of a Tor that is about to be started, created if missing
     * @return the working directory
     * @throws IllegalStateException if the directory of the Tor network cannot be downloaded
     */
    public static File seed(File workingDirectory) {
        Path seedDirectory = Path.of(System.getProperty(SEED_DIRECTORY_PROPERTY, DEFAULT_SEED_DIRECTORY)).toAbsolutePath();
        Path downloadDirectory = Path.of(DOWNLOAD_DIRECTORY).toAbsolutePath();
        seed(workingDirectory.toPath(), seedDirectory, downloadDirectory, TorCacheSeed::downloadWithTor);
        return workingDirectory;
    }

    // synchronized: a file lock excludes other processes, not other threads of this one
    static synchronized void seed(Path workingDirectory, Path seedDirectory, Path downloadDirectory, Download download) {
        try {
            Path seed = Files.createDirectories(seedDirectory.resolve(CACHE_DIRECTORY));
            try (FileChannel channel = FileChannel.open(seedDirectory.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock _ = channel.lock()) {
                if (!isFresh(seed)) {
                    renew(seed, downloadDirectory, download);
                }
                copy(seed, workingDirectory.resolve(CACHE_DIRECTORY));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not put the directory of the Tor network into " + workingDirectory, e);
        }
    }

    private static void downloadWithTor(Path torDirectory) {
        // closing stops tor, which writes its files
        EmbeddedTorClient.start(torDirectory.toFile(), List.of(), DOWNLOAD_TIMEOUT, DOWNLOAD_STALL_POLICY).close();
    }

    private static boolean isFresh(Path seed) throws IOException {
        Path consensus = seed.resolve(CONSENSUS);
        return Files.exists(consensus)
                && Files.getLastModifiedTime(consensus).toInstant().isAfter(Instant.now().minus(MAX_AGE));
    }

    private static void renew(Path seed, Path torDirectory, Download download) throws IOException {
        long startedAt = System.nanoTime();
        Path downloaded = Files.createDirectories(torDirectory.resolve(CACHE_DIRECTORY));
        // a tor that finds none of its directory files downloads them all
        clear(downloaded);
        try {
            download.into(torDirectory);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Could not download the directory of the Tor network", e);
        }
        if (!Files.exists(downloaded.resolve(CONSENSUS))) {
            throw new IllegalStateException("Tor left no " + CONSENSUS + " in " + downloaded);
        }
        copy(downloaded, seed);
        log.info("Downloaded the directory of the Tor network in {}ms", Duration.ofNanos(System.nanoTime() - startedAt).toMillis());
    }

    // the copies get the current time, like files that tor wrote itself. the consensus is copied last and
    // gets its name when it is complete: a copy that was interrupted is not taken for a complete one.
    private static void copy(Path source, Path target) throws IOException {
        Files.createDirectories(target);
        clear(target);
        for (Path file : directoryFiles(source)) {
            if (!name(file).equals(CONSENSUS)) {
                Files.copy(file, target.resolve(name(file)));
            }
        }
        Path incomplete = target.resolve(CONSENSUS + INCOMPLETE_SUFFIX);
        Files.copy(source.resolve(CONSENSUS), incomplete);
        Files.move(incomplete, target.resolve(CONSENSUS), StandardCopyOption.ATOMIC_MOVE);
    }

    // the consensus is removed first, for the same reason it is copied last
    private static void clear(Path cache) throws IOException {
        Files.deleteIfExists(cache.resolve(CONSENSUS));
        for (Path file : directoryFiles(cache)) {
            Files.delete(file);
        }
    }

    private static List<Path> directoryFiles(Path cache) throws IOException {
        try (Stream<Path> files = Files.list(cache)) {
            return files.filter(it -> name(it).startsWith(DIRECTORY_FILE_PREFIX)).toList();
        }
    }

    private static String name(Path file) {
        return file.toFile().getName();
    }
}
