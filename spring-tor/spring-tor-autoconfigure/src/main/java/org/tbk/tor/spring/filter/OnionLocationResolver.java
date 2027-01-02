package org.tbk.tor.spring.filter;

import org.springframework.http.HttpMethod;
import org.springframework.web.util.UriComponentsBuilder;
import org.tbk.tor.OnionServiceDefinition;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Decides whether a response tells the visitor about the onion service, for servlet and reactive applications.
 *
 * <p>For the {@code Onion-Location} header to be valid the following conditions need to be fulfilled:
 * <ul>
 * <li>The Onion-Location value must be a valid URL with "http:" or "https:" protocol and a .onion hostname.
 * <li>The webpage defining the Onion-Location header must be served over HTTPS.
 * <li>The webpage defining the Onion-Location header must not be an onion site.
 * </ul>
 *
 * <p>See <a href="https://gitweb.torproject.org/tor-browser-spec.git/tree/proposals/100-onion-location-header.txt">specification on torproject.org</a>
 */
final class OnionLocationResolver {
    static final String HEADER_NAME = "Onion-Location";

    @Nullable
    private final OnionServiceDefinition onionService;

    private boolean allowOnLocalhostWithHttp;

    OnionLocationResolver(@Nullable OnionServiceDefinition onionService) {
        this.onionService = onionService;
    }

    /**
     * Returns the value of the header.
     *
     * @param method the http method
     * @param host   the host as requested by the visitor, null if it is unknown
     * @param path   the path as requested by the visitor, i.e. still encoded
     * @param secure whether the visitor uses https
     * @return the url of the page at the onion service, empty if the header must not be added
     */
    Optional<String> resolve(String method, @Nullable String host, String path, boolean secure) {
        if (onionService == null || !isSupported(method, host, secure)) {
            return Optional.empty();
        }
        // ask for the address last: it is read from a file until tor has created it
        return onionService.getUrl()
                .map(url -> UriComponentsBuilder.fromUriString(url).path(path).build().toUriString());
    }

    private boolean isSupported(String method, @Nullable String host, boolean secure) {
        boolean isSupportedMethod = HttpMethod.GET.matches(method)
                || HttpMethod.HEAD.matches(method)
                || HttpMethod.OPTIONS.matches(method);
        boolean isAllowedOnLocalhostWithHttp = allowOnLocalhostWithHttp
                && ("localhost".equals(host) || "127.0.0.1".equals(host));

        // assume served by onion site if we cannot determine. let's play it safe.
        boolean isServedByNonOnionSite = host != null && !host.endsWith(".onion");

        return isSupportedMethod
                && (secure || isAllowedOnLocalhostWithHttp)
                && isServedByNonOnionSite;
    }

    boolean isAllowOnLocalhostWithHttp() {
        return allowOnLocalhostWithHttp;
    }

    void setAllowOnLocalhostWithHttp(boolean allowOnLocalhostWithHttp) {
        this.allowOnLocalhostWithHttp = allowOnLocalhostWithHttp;
    }
}
