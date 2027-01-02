package org.tbk.tor.socks;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.LockSupport;

import static java.util.Objects.requireNonNullElse;

/**
 * A SOCKS5 proxy for tests that records the requests and, instead of connecting to the target,
 * answers like an HTTP server: the response body is the SOCKS username of the connection.
 */
public final class FakeSocks5Server implements Closeable {

    /**
     * A connect request received by the server.
     *
     * @param username    the SOCKS username, or {@code null} if no authentication took place
     * @param password    the SOCKS password, or {@code null} if no authentication took place
     * @param addressType the SOCKS address type of the target (1: IPv4, 3: domain name, 4: IPv6)
     * @param host        the target host as sent by the client
     * @param port        the target port
     */
    public record ConnectRequest(String username, String password, int addressType, String host, int port) {
    }

    private final ServerSocket serverSocket;
    private final List<ConnectRequest> requests = new CopyOnWriteArrayList<>();
    private final Queue<String> nextResponseHeads = new ConcurrentLinkedQueue<>();
    private final Thread acceptThread;

    private volatile int selectedMethod = 2;
    private volatile int authStatus;
    private volatile int connectReply;
    private volatile int connectReplyVersion = 5;
    private volatile int boundAddressType = 1;
    private volatile Duration replyDelay = Duration.ZERO;

    @SuppressFBWarnings(value = "UNENCRYPTED_SERVER_SOCKET", justification = "SOCKS is a plain text protocol")
    public FakeSocks5Server() throws IOException {
        this.serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.acceptThread = Thread.ofVirtual().name("fake-socks5-server").start(this::acceptLoop);
    }

    public InetSocketAddress getAddress() {
        return new InetSocketAddress(serverSocket.getInetAddress(), serverSocket.getLocalPort());
    }

    public List<ConnectRequest> getRequests() {
        return List.copyOf(requests);
    }

    /**
     * Sets the authentication method the server selects, e.g. {@code 0xff} for "no acceptable methods".
     */
    public FakeSocks5Server withSelectedMethod(int method) {
        this.selectedMethod = method;
        return this;
    }

    /**
     * Sets the status of the username/password authentication, 0 for success.
     */
    public FakeSocks5Server withAuthStatus(int status) {
        this.authStatus = status;
        return this;
    }

    /**
     * Sets the reply code to connect requests, 0 for success.
     */
    public FakeSocks5Server withConnectReply(int reply) {
        this.connectReply = reply;
        return this;
    }

    /**
     * Sets the SOCKS version in replies to connect requests, 5 unless a broken proxy is simulated.
     */
    public FakeSocks5Server withConnectReplyVersion(int version) {
        this.connectReplyVersion = version;
        return this;
    }

    /**
     * Sets the address type of the bound address in successful replies (1: IPv4, 3: domain name, 4: IPv6),
     * other values are sent with an IPv4 sized address.
     */
    public FakeSocks5Server withBoundAddressType(int addressType) {
        this.boundAddressType = addressType;
        return this;
    }

    /**
     * Lets the server wait before each byte of the SOCKS handshake it sends (2 for the method, 2 for the authentication
     * and, with an IPv4 address, 10 for the connect request).
     */
    public FakeSocks5Server withReplyDelay(Duration delayPerByte) {
        this.replyDelay = delayPerByte;
        return this;
    }

    /**
     * Answers the next HTTP request with the given status and headers instead of "200 OK",
     * e.g. {@code "302 Found", "Location: http://example.org/"}.
     */
    public FakeSocks5Server withNextResponse(String... statusAndHeaders) {
        this.nextResponseHeads.add(String.join("\r\n", statusAndHeaders));
        return this;
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        acceptThread.interrupt();
        try {
            acceptThread.join(); // the port accepts connections until the thread has noticed
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                Thread.ofVirtual().start(() -> handle(socket));
            } catch (IOException _) {
                // server socket has been closed
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true); // the reply delay is the only one
            DataInputStream in = new DataInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();

            in.readUnsignedByte(); // version
            in.readFully(new byte[in.readUnsignedByte()]); // offered methods
            reply(output, new byte[]{5, (byte) selectedMethod});
            if (selectedMethod == 0xff) {
                return;
            }

            String username = null;
            String password = null;
            if (selectedMethod == 2) {
                in.readUnsignedByte(); // version of the subnegotiation
                username = readString(in, in.readUnsignedByte());
                password = readString(in, in.readUnsignedByte());
                reply(output, new byte[]{1, (byte) authStatus});
                if (authStatus != 0) {
                    return;
                }
            }

            in.readUnsignedByte(); // version
            in.readUnsignedByte(); // command
            in.readUnsignedByte(); // reserved
            int addressType = in.readUnsignedByte();
            String host = switch (addressType) {
                case 1 -> InetAddress.getByAddress(readBytes(in, 4)).getHostAddress();
                case 4 -> InetAddress.getByAddress(readBytes(in, 16)).getHostAddress();
                default -> readString(in, in.readUnsignedByte());
            };
            int port = in.readUnsignedShort();
            requests.add(new ConnectRequest(username, password, addressType, host, port));

            reply(output, connectReplyBytes());
            if (connectReply != 0) {
                return;
            }

            serveHttp(in, output, username == null ? "anonymous" : username);
        } catch (IOException _) {
            // client went away
        }
    }

    private void reply(OutputStream output, byte[] bytes) throws IOException {
        if (replyDelay.isZero()) {
            output.write(bytes);
            return;
        }
        for (byte b : bytes) {
            LockSupport.parkNanos(replyDelay.toNanos());
            output.write(b);
        }
    }

    private byte[] connectReplyBytes() {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        reply.writeBytes(new byte[]{(byte) connectReplyVersion, (byte) connectReply, 0, (byte) boundAddressType});
        switch (boundAddressType) {
            case 3 -> {
                byte[] name = "localhost".getBytes(StandardCharsets.US_ASCII);
                reply.write(name.length);
                reply.writeBytes(name);
            }
            case 4 -> reply.writeBytes(new byte[16]);
            default -> reply.writeBytes(new byte[4]);
        }
        reply.writeBytes(new byte[]{0, 0}); // bound port
        return reply.toByteArray();
    }

    private void serveHttp(DataInputStream in, OutputStream output, String body) throws IOException {
        // read the request head
        int matched = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < end.length) {
            int b = in.read();
            if (b < 0) {
                return;
            }
            matched = b == end[matched] ? matched + 1 : (b == end[0] ? 1 : 0);
        }

        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        String statusAndHeaders = requireNonNullElse(nextResponseHeads.poll(), "200 OK");
        String head = "HTTP/1.1 " + statusAndHeaders + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + content.length + "\r\n"
                + "Connection: close\r\n\r\n";
        output.write(head.getBytes(StandardCharsets.US_ASCII));
        output.write(content);
        output.flush();
    }

    private static byte[] readBytes(DataInputStream in, int length) throws IOException {
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private static String readString(DataInputStream in, int length) throws IOException {
        return new String(readBytes(in, length), StandardCharsets.UTF_8);
    }
}
