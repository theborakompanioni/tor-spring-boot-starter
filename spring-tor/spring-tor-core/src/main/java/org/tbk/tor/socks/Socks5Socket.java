package org.tbk.tor.socks;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static java.util.Objects.requireNonNull;

/**
 * A socket that connects through a SOCKS5 proxy with username/password authentication (RFC 1928, RFC 1929).
 *
 * <p>Unlike the JDK's built-in SOCKS support, which takes credentials from the global
 * {@link java.net.Authenticator}, credentials are given per socket. Tor uses them to isolate streams:
 * connections with different credentials are put on different circuits ({@code IsolateSOCKSAuth}).
 *
 * <p>Pass an {@link InetSocketAddress#createUnresolved(String, int) unresolved} address to
 * {@link #connect(SocketAddress, int)} to let the proxy resolve the hostname. This avoids DNS leaks
 * and is required to reach onion services.
 */
public final class Socks5Socket extends Socket {

    private static final int SOCKS_VERSION = 5;
    private static final int METHOD_USERNAME_PASSWORD = 2;
    private static final int METHOD_NO_ACCEPTABLE_METHODS = 0xff;
    private static final int AUTH_VERSION = 1;
    private static final int CMD_CONNECT = 1;
    private static final int ATYP_IPV4 = 1;
    private static final int ATYP_DOMAIN = 3;
    private static final int ATYP_IPV6 = 4;
    private static final int MAX_FIELD_LENGTH = 255;

    private static final String ISOLATION_PASSWORD = "tor-spring-boot-starter";

    private final InetSocketAddress proxyAddress;
    private final byte[] username;
    private final byte[] password;

    /**
     * Creates a socket whose connections are isolated by Tor from connections with other isolation keys.
     *
     * <p>The isolation key is sent as SOCKS username. It is not a secret: do not use sensitive data.
     *
     * @param proxyAddress the address of Tor's SOCKS5 proxy
     * @param isolationKey connections with the same key may share circuits, connections with different keys do not
     * @return an unconnected socket
     */
    public static Socks5Socket isolated(InetSocketAddress proxyAddress, String isolationKey) {
        return new Socks5Socket(proxyAddress, isolationKey, ISOLATION_PASSWORD);
    }

    /**
     * Validates an isolation key.
     *
     * @param isolationKey the isolation key
     * @return the given isolation key
     * @throws IllegalArgumentException if the key does not have 1 to 255 bytes in UTF-8
     */
    public static String requireValidIsolationKey(String isolationKey) {
        requireField(isolationKey, "isolationKey");
        return isolationKey;
    }

    /**
     * Creates an unconnected socket.
     *
     * @param proxyAddress the address of the SOCKS5 proxy
     * @param username     the username, 1 to 255 bytes in UTF-8
     * @param password     the password, 1 to 255 bytes in UTF-8
     */
    @SuppressFBWarnings(value = "UNENCRYPTED_SOCKET", justification = "SOCKS is plain text, protocols on top may use TLS")
    public Socks5Socket(InetSocketAddress proxyAddress, String username, String password) {
        // validate before the socket is created
        this.proxyAddress = requireNonNull(proxyAddress, "'proxyAddress' must not be null");
        this.username = requireField(username, "username");
        this.password = requireField(password, "password");
        // connect to the SOCKS proxy directly: Socket() would use a SOCKS proxy of the default ProxySelector
        super(Proxy.NO_PROXY);
    }

    private static byte[] requireField(String value, String name) {
        requireNonNull(value, () -> "'" + name + "' must not be null");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > MAX_FIELD_LENGTH) {
            throw new IllegalArgumentException("'" + name + "' must have 1 to " + MAX_FIELD_LENGTH + " bytes in UTF-8");
        }
        return bytes;
    }

    /**
     * Connects to the proxy and asks it to connect to the given endpoint.
     *
     * @param endpoint the target, preferably unresolved so that the proxy resolves the hostname
     * @param timeout  the timeout in milliseconds for connecting to the proxy and the SOCKS handshake altogether, 0 for none
     */
    @Override
    public void connect(SocketAddress endpoint, int timeout) throws IOException {
        if (!(endpoint instanceof InetSocketAddress target)) {
            throw new IllegalArgumentException("Unsupported address type: " + endpoint);
        }

        // resolves the proxy's host for each connection, like the JDK's SOCKS support does: e.g. the host of a tor
        // sidecar might not have been resolvable when the application started, or its address might have changed
        InetSocketAddress proxy = new InetSocketAddress(proxyAddress.getHostString(), proxyAddress.getPort());

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        super.connect(proxy, timeout);

        int previousTimeout = getSoTimeout();
        try {
            setSoTimeout(0);

            DataInputStream in = new DataInputStream(timeout == 0 ? getInputStream() : new DeadlineInputStream(getInputStream(), deadline));
            OutputStream output = getOutputStream();
            authenticate(in, output);
            requestConnect(in, output, target);
        } catch (IOException e) {
            close();
            throw e;
        } finally {
            if (!isClosed()) {
                setSoTimeout(previousTimeout);
            }
        }
    }

    private void authenticate(DataInputStream in, OutputStream output) throws IOException {
        output.write(new byte[]{SOCKS_VERSION, 1, METHOD_USERNAME_PASSWORD});
        output.flush();

        int version = in.readUnsignedByte();
        int method = in.readUnsignedByte();
        if (version != SOCKS_VERSION) {
            throw new IOException("Not a SOCKS5 proxy (version " + version + ")");
        }
        if (method != METHOD_USERNAME_PASSWORD) {
            throw new IOException(method == METHOD_NO_ACCEPTABLE_METHODS
                    ? "SOCKS proxy does not support username/password authentication"
                    : "SOCKS proxy selected an unsupported authentication method (" + method + ")");
        }

        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(AUTH_VERSION);
        request.write(username.length);
        request.writeBytes(username);
        request.write(password.length);
        request.writeBytes(password);
        output.write(request.toByteArray());
        output.flush();

        in.readUnsignedByte(); // version of the subnegotiation
        int status = in.readUnsignedByte();
        if (status != 0) {
            throw new IOException("SOCKS authentication failed (status " + status + ")");
        }
    }

    private static void requestConnect(DataInputStream in, OutputStream output, InetSocketAddress target) throws IOException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.writeBytes(new byte[]{SOCKS_VERSION, CMD_CONNECT, 0});
        if (target.isUnresolved()) {
            byte[] host = target.getHostString().getBytes(StandardCharsets.US_ASCII);
            if (host.length == 0 || host.length > MAX_FIELD_LENGTH) {
                throw new IOException("Invalid hostname: " + target.getHostString());
            }
            request.write(ATYP_DOMAIN);
            request.write(host.length);
            request.writeBytes(host);
        } else {
            byte[] address = target.getAddress().getAddress();
            request.write(address.length == 4 ? ATYP_IPV4 : ATYP_IPV6);
            request.writeBytes(address);
        }
        request.write((target.getPort() >> 8) & 0xff);
        request.write(target.getPort() & 0xff);
        output.write(request.toByteArray());
        output.flush();

        int version = in.readUnsignedByte();
        int reply = in.readUnsignedByte();
        if (version != SOCKS_VERSION) {
            throw new IOException("Not a SOCKS5 proxy (version " + version + ")");
        }
        if (reply != 0) {
            throw new IOException("SOCKS proxy could not connect to " + target.getHostString() + ":" + target.getPort()
                    + ": " + describeReply(reply));
        }
        in.readUnsignedByte(); // reserved

        int addressType = in.readUnsignedByte();
        int addressLength = switch (addressType) {
            case ATYP_IPV4 -> 4;
            case ATYP_IPV6 -> 16;
            case ATYP_DOMAIN -> in.readUnsignedByte();
            default -> throw new IOException("Unknown SOCKS address type " + addressType);
        };
        in.readFully(new byte[addressLength + 2]); // bound address and port: not needed
    }

    private static String describeReply(int reply) {
        return switch (reply) {
            case 1 -> "general failure";
            case 2 -> "connection not allowed by ruleset";
            case 3 -> "network unreachable";
            case 4 -> "host unreachable";
            case 5 -> "connection refused";
            case 6 -> "TTL expired";
            case 7 -> "command not supported";
            case 8 -> "address type not supported";
            default -> "reply code " + reply;
        };
    }

    /**
     * Limits the time of all reads together: a slow proxy must not get the whole timeout for each of them.
     */
    private final class DeadlineInputStream extends FilterInputStream {
        private final long deadline;

        DeadlineInputStream(InputStream in, long deadline) {
            super(in);
            this.deadline = deadline;
        }

        @Override
        public int read() throws IOException {
            applyRemainingTime();
            return super.read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            applyRemainingTime();
            return super.read(bytes, offset, length);
        }

        private void applyRemainingTime() throws IOException {
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0) { // 0 would mean no timeout
                throw new SocketTimeoutException("SOCKS proxy did not answer in time");
            }
            setSoTimeout((int) remaining);
        }
    }

    @Override
    public String toString() {
        return "Socks5Socket[proxy=" + proxyAddress + ", " + super.toString() + "]";
    }
}
