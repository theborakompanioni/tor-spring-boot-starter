package org.tbk.tor.embedded;

import java.io.File;
import java.util.Arrays;
import java.util.Optional;

/**
 * Finds the tor process that an {@link EmbeddedTorClient} has started.
 */
final class TorProcess {

    private TorProcess() {
        throw new UnsupportedOperationException();
    }

    static Optional<ProcessHandle> find(File workingDirectory) {
        String directory = workingDirectory.getAbsoluteFile().toPath().normalize().toString();
        return ProcessHandle.current().children()
                .filter(it -> it.info().arguments().stream()
                        .flatMap(Arrays::stream)
                        .anyMatch(argument -> argument.startsWith(directory + File.separator)))
                .findFirst();
    }

    static ProcessHandle of(File workingDirectory) {
        return find(workingDirectory).orElseThrow(() -> new IllegalStateException("no tor process in " + workingDirectory));
    }
}
