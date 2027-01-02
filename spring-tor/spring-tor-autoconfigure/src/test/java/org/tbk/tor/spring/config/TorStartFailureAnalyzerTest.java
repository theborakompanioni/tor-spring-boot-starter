package org.tbk.tor.spring.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.UnsatisfiedDependencyException;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.tbk.tor.TorStartException;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(OutputCaptureExtension.class)
class TorStartFailureAnalyzerTest {

    private final TorStartFailureAnalyzer sut = new TorStartFailureAnalyzer();

    @EnableAutoConfiguration
    static class Application {
    }

    @Test
    void itShouldTellWhatHappenedAndWhatToDo() {
        TorStartException failure = new TorStartException("Tor is on strike", "Negotiate.", new IOException("boom"));
        // a bean that depends on tor fails to start
        Exception startupFailure = new UnsatisfiedDependencyException("myConfiguration", "myService", "torClient",
                new BeanCreationException("torClient", "Factory method threw exception", failure));

        FailureAnalysis analysis = sut.analyze(startupFailure);

        assertThat(analysis.getDescription(), is("Tor is on strike"));
        assertThat(analysis.getAction(), startsWith("Negotiate.\n"));
        assertThat("the library does not know the names of the properties", analysis.getAction(), allOf(
                containsString("org.tbk.tor.startup-timeout"),
                containsString("org.tbk.tor.working-directory"),
                containsString("org.tbk.tor.mode=external")
        ));
        assertThat(analysis.getCause(), is(sameInstance(failure)));
    }

    @Test
    void itShouldIgnoreOtherFailures() {
        assertThat(sut.analyze(new BeanCreationException("torClient", new IllegalStateException("boom"))), is(nullValue()));
    }

    @Test
    void itShouldReportThatTheWorkingDirectoryIsInUse(@TempDir Path workingDirectory, CapturedOutput output) throws IOException {
        SpringApplicationBuilder application = new SpringApplicationBuilder(Application.class)
                .web(WebApplicationType.NONE)
                .properties("org.tbk.tor.working-directory=" + workingDirectory);

        try (FileChannel channel = FileChannel.open(workingDirectory.resolve(".tor-client.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var _ = channel.lock()) {
            assertThrows(BeanCreationException.class, application::run);
        }

        assertThat(output.getAll(), stringContainsInOrder(
                "APPLICATION FAILED TO START",
                "Description:",
                "Working directory " + workingDirectory + " is locked by this JVM",
                "Action:",
                "use another one",
                "org.tbk.tor.working-directory"
        ));
        assertThat("the report replaces the stack trace", output.getAll(), not(containsString("\tat ")));
    }
}
