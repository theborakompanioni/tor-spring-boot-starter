package com.example.nostr;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.tbk.nostr.proto.Event;
import org.tbk.nostr.proto.Filter;
import org.tbk.nostr.proto.OkResponse;
import org.tbk.nostr.relay.NostrSupport;
import org.tbk.nostr.store.EventStore;
import org.tbk.nostr.store.IngestResult;
import org.tbk.nostr.store.StoreConfig;
import org.tbk.nostr.store.StoredEvent;
import org.tbk.nostr.store.sqlite.SqliteEventStores;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;

/**
 * Keeps the events of the relay in a database of their own: the store does not support the one of the application (h2).
 *
 * <p>Needed with version 0.7.0 of the nostr starters. Later ones create these beans.
 */
@Configuration(proxyBeanMethods = false)
class RelayConfig {

    @Bean
    EventStore eventStore(StoreConfig config, @Value("${app.relay.database}") String url) {
        return SqliteEventStores.open(url, config);
    }

    @Bean
    NostrSupport nostrSupport(EventStore store) {
        return new NostrSupport() {
            @Override
            public Mono<OkResponse> createEvent(Event event) {
                return Mono.fromCallable(() -> toOkResponse(event, store.ingest(event)));
            }

            @Override
            public Flux<Event> findAll(Collection<Filter> filters) {
                return Flux.defer(() -> Flux.fromIterable(store.query(filters))).map(StoredEvent::toEvent);
            }
        };
    }

    private static OkResponse toOkResponse(Event event, IngestResult result) {
        OkResponse.Builder ok = OkResponse.newBuilder().setEventId(event.getId());
        return switch (result.status()) {
            case STORED, EPHEMERAL -> ok.setSuccess(true).build();
            case DUPLICATE -> ok.setSuccess(true).setMessage("duplicate: already have this event").build();
            default -> ok.setSuccess(false).setMessage("error: " + result.status()).build();
        };
    }
}
