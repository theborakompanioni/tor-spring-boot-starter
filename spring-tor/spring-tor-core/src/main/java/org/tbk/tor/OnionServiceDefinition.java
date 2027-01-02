package org.tbk.tor;

import com.google.common.base.MoreObjects;
import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import lombok.*;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

@Value
@Builder
public class OnionServiceDefinition {

    private static final int DEFAULT_HTTP_PORT = 80;

    @Nullable
    String name;

    @NonNull
    Integer virtualPort;

    @NonNull
    String host;

    @NonNull
    Integer port;

    @NonNull
    File directory;

    // only remembers the address once tor has created it
    @Getter(value = AccessLevel.NONE)
    Supplier<String> onionAddress = Suppliers.memoize(this::readOnionAddress);

    public String getName() {
        return Optional.ofNullable(name)
                .orElseGet(directory::getName);
    }

    public int getVirtualPort() {
        return virtualPort;
    }

    public int getPort() {
        return port;
    }

    /**
     * Returns the onion address, e.g. {@code <address>.onion}. Tor creates it when it publishes the onion service for the first time.
     *
     * @return the onion address, empty if Tor has not created it yet
     */
    public Optional<String> getOnionAddress() {
        try {
            return Optional.of(onionAddress.get());
        } catch (IllegalStateException _) {
            return Optional.empty();
        }
    }

    private String readOnionAddress() {
        Path hostname = directory.toPath().resolve("hostname");
        try {
            return Files.readAllLines(hostname, StandardCharsets.UTF_8).stream().findFirst()
                    .filter(it -> !it.isBlank())
                    .orElseThrow(() -> new IllegalStateException("File is empty: " + hostname));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Returns the url at which the onion service is reachable, e.g. {@code http://<address>.onion}. It only contains
     * the port if it is not the default one, and has no path and no slash at the end.
     *
     * @return the url, empty if the onion address is not known (see {@link #getOnionAddress()})
     */
    public Optional<String> getUrl() {
        return getOnionAddress()
                .map(it -> "http://" + it + (virtualPort == DEFAULT_HTTP_PORT ? "" : ":" + virtualPort));
    }

    @Override
    public String toString() {
        return MoreObjects.toStringHelper(this)
                .add("onionAddress", getOnionAddress().orElse("unknown"))
                .add("virtualPort", virtualPort)
                .add("host", host)
                .add("port", port)
                .add("directory", directory.getAbsolutePath())
                .toString();
    }
}
