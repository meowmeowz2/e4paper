package link.e4paper.p2p;

import link.e4paper.E4PaperPlugin;
import link.e4mc.iroh.Connection;
import link.e4mc.iroh.Endpoint;
import link.e4mc.iroh.NativeException;
import link.e4mc.iroh.Stream;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * e4all-compatible direct-only Iroh host. Each accepted Iroh bidirectional
 * stream is bridged to the Paper server's existing local TCP listener.
 */
public final class P2PHostSession {
    private static final byte[] GAME_ALPN = "e4mc-dialtone".getBytes(StandardCharsets.UTF_8);
    private static final int STREAM_CHUNK_BYTES = 256 * 1024;

    private final E4PaperPlugin plugin;
    private final String localHost;
    private final int localPort;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Endpoint endpoint;
    private volatile Thread dispatcher;
    private volatile String connectionCode;

    public P2PHostSession(E4PaperPlugin plugin, String localHost, int localPort) {
        this.plugin = plugin;
        this.localHost = localHost;
        this.localPort = localPort;
    }

    public synchronized void start() throws Exception {
        if (running.get()) return;
        if (localPort < 1 || localPort > 65535) {
            throw new IllegalArgumentException("Invalid local Minecraft port: " + localPort);
        }

        P2PNativeLibrary.load(plugin);
        Endpoint created = new Endpoint(new byte[][]{GAME_ALPN});
        endpoint = created;
        running.set(true);

        dispatcher = new Thread(() -> dispatchCallbacks(created), "e4paper-p2p-iroh-dispatch");
        dispatcher.setDaemon(true);
        dispatcher.start();

        created.watchAddress(new link.e4mc.iroh.Resolvable<>() {
            @Override public void resolve(String ticket) { publishTicket(ticket); }
            @Override public void reject(Throwable error) {
                plugin.getLogger().warning("e4all P2P ticket watch failed: " + error.getMessage());
            }
        });

        String initial = created.address();
        if (initial != null && !initial.isBlank()) publishTicket(initial);

        created.waitOnline().whenComplete((ticket, error) -> {
            if (!running.get()) return;
            if (error != null) {
                plugin.getLogger().warning("e4all P2P endpoint did not become online: " + error.getMessage());
                return;
            }
            publishTicket(ticket);
        });

        acceptNext(created);
    }

    private void publishTicket(String rawTicket) {
        if (!running.get() || rawTicket == null || rawTicket.isBlank()) return;
        String ticket = rawTicket.trim();
        try {
            String sanitized = Endpoint.sanitizeTicket(ticket);
            if (sanitized != null && !sanitized.isBlank()) ticket = sanitized.trim();
        } catch (Throwable error) {
            plugin.getLogger().fine("Could not sanitize e4all P2P ticket: " + error.getMessage());
        }
        String code = ticket.startsWith("v1_") ? ticket : "v1_" + ticket;
        if (code.equals(connectionCode)) return;
        connectionCode = code;
        plugin.onP2PCodeAssigned(code);
    }

    private void dispatchCallbacks(Endpoint activeEndpoint) {
        while (running.get() && endpoint == activeEndpoint) {
            try {
                Runnable callback = activeEndpoint.pollCallbackLoop();
                if (callback != null) callback.run();
            } catch (NativeException error) {
                if (running.get()) plugin.getLogger().fine("Iroh callback notice: " + error.getMessage());
            } catch (Throwable error) {
                if (running.get()) plugin.getLogger().warning("Iroh callback loop error: " + error.getMessage());
            }
        }
    }

    private void acceptNext(Endpoint activeEndpoint) {
        if (!running.get() || endpoint != activeEndpoint) return;
        activeEndpoint.accept().whenComplete((preConnection, acceptError) -> {
            if (!running.get() || endpoint != activeEndpoint) return;
            if (acceptError != null) {
                plugin.getLogger().warning("e4all P2P accept failed: " + acceptError.getMessage());
                retryAccept(activeEndpoint);
                return;
            }

            // Keep the listener accepting while the accepted handshake completes.
            acceptNext(activeEndpoint);
            preConnection.whenComplete((connection, connectionError) -> {
                if (connectionError != null || connection == null) {
                    if (running.get()) plugin.getLogger().fine("Rejected incoming e4all P2P handshake.");
                    return;
                }
                connection.acceptBi().whenComplete((stream, streamError) -> {
                    if (streamError != null || stream == null) {
                        connection.close();
                        if (running.get()) plugin.getLogger().warning("Could not accept e4all game stream: " + streamError);
                        return;
                    }
                    bridge(stream, connection);
                });
            });
        });
    }

    private void retryAccept(Endpoint activeEndpoint) {
        CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() -> acceptNext(activeEndpoint));
    }

    private void bridge(Stream stream, Connection connection) {
        Socket socket = new Socket();
        AtomicBoolean bridgeClosed = new AtomicBoolean();
        MinecraftCompressionBridge compressionBridge = new MinecraftCompressionBridge(
                message -> plugin.getLogger().info(message));
        java.util.concurrent.atomic.AtomicLong toMinecraftBytes = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicLong fromMinecraftBytes = new java.util.concurrent.atomic.AtomicLong();

        try {
            socket.connect(new InetSocketAddress(localHost, localPort), 5000);
            socket.setTcpNoDelay(true);
            plugin.getLogger().info("Accepted an e4all P2P game connection; bridging to "
                    + localHost + ":" + localPort + ".");
        } catch (Exception error) {
            closeBridge(bridgeClosed, socket, stream, connection);
            plugin.getLogger().warning("Could not connect P2P stream to local Paper server: " + error);
            return;
        }

        Thread toMinecraft = new Thread(() -> {
            try {
                OutputStream out = socket.getOutputStream();
                while (running.get() && !bridgeClosed.get()) {
                    byte[] bytes = stream.read(STREAM_CHUNK_BYTES).get(60, TimeUnit.SECONDS);
                    if (bytes == null || bytes.length == 0) {
                        throw new java.io.EOFException("e4all Iroh stream reached EOF");
                    }
                    long total = toMinecraftBytes.addAndGet(bytes.length);
                    if (total == bytes.length) {
                        plugin.getLogger().info("P2P bridge received its first " + bytes.length
                                + " bytes from e4all for Paper; first bytes (hex): " + hexPrefix(bytes, 64));
                    }
                    byte[] adapted = compressionBridge.fromClient(bytes);
                    if (adapted.length > 0) {
                        out.write(adapted);
                        out.flush();
                    }
                }
            } catch (Throwable error) {
                if (running.get() && !bridgeClosed.get()) {
                    plugin.getLogger().warning("P2P bridge e4all-to-Paper direction stopped after "
                            + toMinecraftBytes.get() + " bytes: " + describe(error));
                }
            } finally {
                closeBridge(bridgeClosed, socket, stream, connection);
            }
        }, "e4paper-p2p-to-minecraft");

        Thread fromMinecraft = new Thread(() -> {
            byte[] buffer = new byte[STREAM_CHUNK_BYTES];
            try {
                InputStream in = socket.getInputStream();
                while (running.get() && !bridgeClosed.get()) {
                    int count = in.read(buffer);
                    if (count < 0) {
                        throw new java.io.EOFException("Paper TCP connection reached EOF");
                    }
                    if (count == 0) continue;
                    long total = fromMinecraftBytes.addAndGet(count);
                    if (total == count) {
                        byte[] firstBytes = java.util.Arrays.copyOf(buffer, count);
                        plugin.getLogger().info("P2P bridge forwarded its first " + count
                                + " bytes from Paper to e4all; first bytes (hex): " + hexPrefix(firstBytes, 64));
                    }
                    byte[] incoming = java.util.Arrays.copyOf(buffer, count);
                    byte[] adapted = compressionBridge.fromServer(incoming);
                    if (adapted.length > 0) {
                        stream.write(adapted, adapted.length).get(60, TimeUnit.SECONDS);
                    }
                }
            } catch (Throwable error) {
                if (running.get() && !bridgeClosed.get()) {
                    plugin.getLogger().warning("P2P bridge Paper-to-e4all direction stopped after "
                            + fromMinecraftBytes.get() + " bytes: " + describe(error));
                }
            } finally {
                closeBridge(bridgeClosed, socket, stream, connection);
            }
        }, "e4paper-p2p-from-minecraft");

        toMinecraft.setDaemon(true);
        fromMinecraft.setDaemon(true);
        toMinecraft.start();
        fromMinecraft.start();
    }

    private static String hexPrefix(byte[] bytes, int maxBytes) {
        int length = Math.min(bytes.length, maxBytes);
        StringBuilder hex = new StringBuilder(length * 3);
        for (int i = 0; i < length; i++) {
            if (i > 0) hex.append(' ');
            hex.append(String.format("%02X", bytes[i] & 0xff));
        }
        if (bytes.length > length) hex.append(" ...");
        return hex.toString();
    }

    private static String describe(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return current.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static void closeBridge(AtomicBoolean bridgeClosed, Socket socket,
                                    Stream stream, Connection connection) {
        if (!bridgeClosed.compareAndSet(false, true)) return;
        closeQuietly(socket, stream, connection);
    }

    private static void closeQuietly(Socket socket, Stream stream, Connection connection) {
        try { socket.close(); } catch (Throwable ignored) {}
        try { stream.close(); } catch (Throwable ignored) {}
        try { connection.close(); } catch (Throwable ignored) {}
    }

    public boolean isRunning() { return running.get(); }
    public String connectionCode() { return connectionCode; }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) return;
        Endpoint current = endpoint;
        endpoint = null;
        if (current != null) {
            try {
                current.closeAsync().get(3, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
            try { current.close(); } catch (Throwable ignored) {}
        }
        Thread thread = dispatcher;
        dispatcher = null;
        if (thread != null) thread.interrupt();
        connectionCode = null;
    }
}
