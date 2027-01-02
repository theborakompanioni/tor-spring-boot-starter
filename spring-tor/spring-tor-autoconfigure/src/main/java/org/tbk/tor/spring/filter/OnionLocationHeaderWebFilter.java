package org.tbk.tor.spring.filter;

import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.tbk.tor.OnionServiceDefinition;
import reactor.core.publisher.Mono;

import java.net.URI;

import static java.util.Objects.requireNonNull;
import static org.tbk.tor.spring.filter.OnionLocationResolver.HEADER_NAME;

/**
 * Adds the {@code Onion-Location} header in reactive applications.
 *
 * <p><strong>Note:</strong> This filter does not extract {@code "Forwarded"} and
 * {@code "X-Forwarded-*"} headers that specify the client-originated address.
 * Please, use {@link org.springframework.web.server.adapter.ForwardedHeaderTransformer},
 * or similar from the underlying server, to extract and use such headers,
 * or to discard them.
 *
 * @see OnionLocationHeaderFilter
 */
public final class OnionLocationHeaderWebFilter implements WebFilter {

    public static OnionLocationHeaderWebFilter noop() {
        return new OnionLocationHeaderWebFilter(new OnionLocationResolver(null));
    }

    public static OnionLocationHeaderWebFilter create(OnionServiceDefinition onionService) {
        return new OnionLocationHeaderWebFilter(new OnionLocationResolver(requireNonNull(onionService)));
    }

    private final OnionLocationResolver resolver;

    private OnionLocationHeaderWebFilter(OnionLocationResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpHeaders responseHeaders = exchange.getResponse().getHeaders();

        if (!responseHeaders.containsHeader(HEADER_NAME)) {
            ServerHttpRequest request = exchange.getRequest();
            URI uri = request.getURI();
            resolver.resolve(request.getMethod().name(), uri.getHost(), uri.getRawPath(), "https".equals(uri.getScheme()))
                    .ifPresent(url -> responseHeaders.add(HEADER_NAME, url));
        }

        return chain.filter(exchange);
    }

    public boolean isAllowOnLocalhostWithHttp() {
        return resolver.isAllowOnLocalhostWithHttp();
    }

    public void setAllowOnLocalhostWithHttp(boolean allowOnLocalhostWithHttp) {
        resolver.setAllowOnLocalhostWithHttp(allowOnLocalhostWithHttp);
    }
}
