package org.tbk.tor.spring.filter;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import org.tbk.tor.OnionServiceDefinition;

import java.io.IOException;

import static java.util.Objects.requireNonNull;
import static org.tbk.tor.spring.filter.OnionLocationResolver.HEADER_NAME;

/**
 * Adds the {@code Onion-Location} header in servlet applications.
 *
 * <p><strong>Note:</strong> This filter does not extract {@code "Forwarded"} and
 * {@code "X-Forwarded-*"} headers that specify the client-originated address.
 * Please, use {@link org.springframework.web.filter.ForwardedHeaderFilter},
 * or similar from the underlying server, to extract and use such headers,
 * or to discard them.
 *
 * @see OnionLocationHeaderWebFilter
 */
public final class OnionLocationHeaderFilter extends OncePerRequestFilter {

    public static OnionLocationHeaderFilter noop() {
        return new OnionLocationHeaderFilter(new OnionLocationResolver(null));
    }

    public static OnionLocationHeaderFilter create(OnionServiceDefinition onionService) {
        return new OnionLocationHeaderFilter(new OnionLocationResolver(requireNonNull(onionService)));
    }

    private final OnionLocationResolver resolver;

    private OnionLocationHeaderFilter(OnionLocationResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    @SuppressFBWarnings(value = "SERVLET_SERVER_NAME", justification = "reasonable usage")
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        if (response.getHeaders(HEADER_NAME).isEmpty()) {
            resolver.resolve(request.getMethod(), request.getServerName(), request.getRequestURI(), request.isSecure())
                    .ifPresent(url -> response.addHeader(HEADER_NAME, url));
        }

        filterChain.doFilter(request, response);
    }

    public boolean isAllowOnLocalhostWithHttp() {
        return resolver.isAllowOnLocalhostWithHttp();
    }

    public void setAllowOnLocalhostWithHttp(boolean allowOnLocalhostWithHttp) {
        resolver.setAllowOnLocalhostWithHttp(allowOnLocalhostWithHttp);
    }
}
