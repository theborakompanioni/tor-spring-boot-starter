package org.tbk.tor.embedded;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;

/**
 * A minimal HTTPS client speaking SOCKS5 with username/password authentication (RFC 1928, RFC 1929).
 *
 * <p>The JDK only supports SOCKS credentials via a global {@link java.net.Authenticator}; this client sends them
 * per connection, which is what Tor uses to isolate streams on separate circuits ({@code IsolateSOCKSAuth}).
 */
final class Socks5HttpClient {

    private static final int SOCKS_VERSION = 5;
    private static final int AUTH_METHOD_USERNAME_PASSWORD = 2;
    private static final int AUTH_VERSION = 1;
    private static final int CMD_CONNECT = 1;
    private static final int ATYP_IPV4 = 1;
    private static final int ATYP_DOMAIN = 3;
    private static final int ATYP_IPV6 = 4;

    private static final int HTTPS_PORT = 443;

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final InetSocketAddress proxy;

    Socks5HttpClient(InetSocketAddress proxy) {
        this.proxy = proxy;
    }

    /**
     * Performs an HTTPS GET request through the SOCKS proxy; the proxy resolves the hostname.
     *
     * @return the response body
     */
    @SuppressFBWarnings(value = "UNENCRYPTED_SOCKET", justification = "SOCKS to the local tor proxy; the tunneled connection uses TLS")
    String get(String username, String password, String host, String path) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(proxy, (int) TIMEOUT.toMillis());
            socket.setSoTimeout((int) TIMEOUT.toMillis());

            DataInputStream socksIn = new DataInputStream(socket.getInputStream());
            authenticate(socket.getOutputStream(), socksIn, username, password);
            connect(socket.getOutputStream(), socksIn, host, HTTPS_PORT);

            try (Socket layered = defaultSslContext().getSocketFactory().createSocket(socket, host, HTTPS_PORT, true)) {
                if (!(layered instanceof SSLSocket tls)) {
                    throw new IOException("Expected a TLS socket, got " + layered.getClass());
                }
                SSLParameters parameters = tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(parameters);
                tls.startHandshake();

                String request = "GET " + path + " HTTP/1.1\r\n"
                        + "Host: " + host + "\r\n"
                        + "Connection: close\r\n\r\n";
                OutputStream out = tls.getOutputStream();
                out.write(request.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                String response = new String(tls.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                int bodyStart = response.indexOf("\r\n\r\n");
                if (!response.startsWith("HTTP/1.1 200") || bodyStart < 0) {
                    throw new IOException("Unexpected HTTP response: " + response);
                }
                return response.substring(bodyStart + 4);
            }
        }
    }

    private static SSLContext defaultSslContext() throws IOException {
        try {
            return SSLContext.getDefault();
        } catch (GeneralSecurityException e) {
            throw new IOException("No default TLS context available", e);
        }
    }

    private static void authenticate(OutputStream out, DataInputStream in, String username, String password) throws IOException {
        out.write(new byte[]{SOCKS_VERSION, 1, AUTH_METHOD_USERNAME_PASSWORD});
        out.flush();
        if (in.readUnsignedByte() != SOCKS_VERSION || in.readUnsignedByte() != AUTH_METHOD_USERNAME_PASSWORD) {
            throw new IOException("SOCKS proxy does not support username/password authentication");
        }

        byte[] user = username.getBytes(StandardCharsets.UTF_8);
        byte[] pass = password.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream auth = new ByteArrayOutputStream();
        auth.write(AUTH_VERSION);
        auth.write(user.length);
        auth.write(user);
        auth.write(pass.length);
        auth.write(pass);
        out.write(auth.toByteArray());
        out.flush();

        if (in.readUnsignedByte() != AUTH_VERSION || in.readUnsignedByte() != 0) {
            throw new IOException("SOCKS authentication failed");
        }
    }

    private static void connect(OutputStream out, DataInputStream in, String host, int port) throws IOException {
        byte[] hostBytes = host.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(new byte[]{SOCKS_VERSION, CMD_CONNECT, 0, ATYP_DOMAIN});
        request.write(hostBytes.length);
        request.write(hostBytes);
        request.write((port >> 8) & 0xff);
        request.write(port & 0xff);
        out.write(request.toByteArray());
        out.flush();

        int version = in.readUnsignedByte();
        int reply = in.readUnsignedByte();
        if (version != SOCKS_VERSION || reply != 0) {
            throw new IOException("SOCKS connect failed with reply code " + reply);
        }
        in.readUnsignedByte(); // reserved

        int addressType = in.readUnsignedByte();
        int addressLength = switch (addressType) {
            case ATYP_IPV4 -> 4;
            case ATYP_IPV6 -> 16;
            case ATYP_DOMAIN -> in.readUnsignedByte();
            default -> throw new IOException("Unknown SOCKS address type " + addressType);
        };
        in.readFully(new byte[addressLength + 2]); // bound address and port
    }
}
