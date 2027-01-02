package com.example.nostr;

import org.tbk.nostr.identity.SimpleSigner;
import org.tbk.nostr.proto.Event;
import org.tbk.nostr.proto.json.JsonWriter;
import org.tbk.nostr.util.MoreEvents;

import java.io.IOException;
import java.util.HexFormat;

/**
 * What a nostr client does first, the same with and without Tor.
 */
final class NostrSession {

    private NostrSession() {
    }

    static void itShouldAnswerRequestsAndAcceptEvents(WebSocketClient relay) throws IOException, InterruptedException {
        relay.send("[\"REQ\",\"s\",{\"limit\":1}]");
        relay.await("[\"EOSE\",\"s\"]");

        Event event = MoreEvents.createFinalizedTextNote(SimpleSigner.random(), "hello");
        relay.send("[\"EVENT\",%s]".formatted(JsonWriter.toJson(event)));
        relay.await("[\"OK\",\"%s\",true".formatted(HexFormat.of().formatHex(event.getId().toByteArray())));
    }
}
