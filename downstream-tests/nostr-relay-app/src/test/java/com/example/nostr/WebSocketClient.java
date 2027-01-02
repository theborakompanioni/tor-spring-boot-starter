package com.example.nostr;

import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

import java.io.IOException;
import java.net.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A websocket client that waits for messages.
 */
final class WebSocketClient implements AutoCloseable {
    // tor tries to connect for two minutes, on several circuits if needed: do not give up earlier
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    // messages, or the exception that ended the connection
    private final BlockingQueue<Object> received = new LinkedBlockingQueue<>();
    private final OkHttpClient client;
    private final WebSocket webSocket;

    /**
     * @param proxy a SOCKS proxy resolves the name of the host itself
     */
    WebSocketClient(String url, Proxy proxy, String... headers) {
        this.client = new OkHttpClient.Builder()
                .proxy(proxy)
                .connectTimeout(TIMEOUT)
                .readTimeout(TIMEOUT)
                .build();
        Request request = new Request.Builder().url(url).headers(Headers.of(headers)).build();
        this.webSocket = client.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onMessage(WebSocket webSocket, String text) {
                received.add(text);
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable failure, Response response) {
                received.add(new IOException(response == null ? "No connection" : "Refused with status " + response.code(), failure));
            }
        });
    }

    /**
     * Sends a message, or queues it until the connection is established.
     */
    void send(String message) {
        webSocket.send(message);
    }

    /**
     * Waits for a message that starts with the given text, and skips others.
     */
    void await(String start) throws IOException, InterruptedException {
        List<String> skipped = new ArrayList<>();
        while (true) {
            switch (received.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                case String message when message.startsWith(start) -> {
                    return;
                }
                case String message -> skipped.add(message);
                case IOException e -> throw e;
                case null, default -> throw new IOException("Expected " + start + ", but received " + skipped);
            }
        }
    }

    @Override
    public void close() {
        webSocket.cancel();
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }
}
