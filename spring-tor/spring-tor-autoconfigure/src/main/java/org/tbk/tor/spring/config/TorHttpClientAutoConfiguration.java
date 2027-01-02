package org.tbk.tor.spring.config;

import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.tbk.tor.TorClient;
import org.tbk.tor.http.client.SimpleTorHttpClient5Builder;
import org.tbk.tor.http.client.TorHttpClient;

import javax.annotation.Nullable;

import static org.tbk.tor.http.client.SimpleTorHttpClient5Builder.DEFAULT_ISOLATION_KEY;

@AutoConfiguration(after = TorAutoConfiguration.class)
@ConditionalOnBooleanProperty(value = "org.tbk.tor.enabled", matchIfMissing = true)
@ConditionalOnClass(SimpleTorHttpClient5Builder.class)
public class TorHttpClientAutoConfiguration {

    // not a candidate for injection by type: it must not clash with, or be mistaken for, a client of the application
    @Bean(name = "torHttpClient", destroyMethod = "close", defaultCandidate = false)
    @ConditionalOnMissingBean(name = "torHttpClient")
    public CloseableHttpClient torHttpClient(TorClient torClient,
                                             ObjectProvider<TorConnectionManagerCustomizer> torConnectionManagerCustomizers,
                                             ObjectProvider<TorHttpClientBuilderCustomizer> torHttpClientBuilderCustomizers) {
        HttpClientBuilder torHttpClientBuilder = SimpleTorHttpClient5Builder.tor(torClient, DEFAULT_ISOLATION_KEY, connections ->
                        torConnectionManagerCustomizers.orderedStream().forEach(customizer -> customizer.customize(connections)))
                .setRetryStrategy(new RetryOnIoErrorStrategy());

        torHttpClientBuilderCustomizers.orderedStream().forEach(customizer -> customizer.customize(torHttpClientBuilder));

        return torHttpClientBuilder
                .build();
    }

    /**
     * Provides the bean {@code torHttpClient}, also a user-defined one, for injection without a qualifier.
     *
     * @return null if an unrelated bean of the application has this name
     */
    @Bean
    @Nullable
    @ConditionalOnMissingBean(TorHttpClient.class)
    public TorHttpClient torHttpClientProvider(@Qualifier("torHttpClient") ObjectProvider<CloseableHttpClient> torHttpClient) {
        CloseableHttpClient client = torHttpClient.getIfAvailable();
        return client == null ? null : () -> client;
    }

    /**
     * Repeats requests after I/O errors only. By default, requests answered with status 429 or 503 would be repeated, too,
     * after the time in the {@code Retry-After} header: the server would decide how long the client waits.
     */
    private static final class RetryOnIoErrorStrategy extends DefaultHttpRequestRetryStrategy {
        @Override
        public boolean retryRequest(HttpResponse response, int execCount, HttpContext context) {
            return false;
        }
    }

    /**
     * Callback interface that can be implemented by beans wishing to customize Tor Http Client config
     * {@link HttpClientBuilder} before it is used.
     */
    @FunctionalInterface
    public interface TorHttpClientBuilderCustomizer {

        /**
         * Customize the Tor Http Client config.
         *
         * <p>Do not replace the connection manager: it is what routes the traffic through Tor. To change its settings, define a
         * {@link TorConnectionManagerCustomizer}.
         *
         * @param config the {@link HttpClientBuilder} to customize
         */
        void customize(HttpClientBuilder config);

    }

    /**
     * Callback interface for beans that change the settings of the connections of the Tor HTTP client, e.g. their maximum number,
     * the connect timeout or TLS. How they get to Tor, and where hostnames are resolved, cannot be changed.
     */
    @FunctionalInterface
    public interface TorConnectionManagerCustomizer {

        /**
         * Customize the connections of the Tor HTTP client.
         *
         * @param connections the builder of the connection manager
         */
        void customize(PoolingHttpClientConnectionManagerBuilder connections);

    }

}
