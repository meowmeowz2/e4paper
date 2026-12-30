package link.e4mc.iroh;

import java.util.concurrent.CompletableFuture;

public final class Endpoint implements AutoCloseable {
    private static final String[] EMPTY_RELAYS = new String[0];

    @SuppressWarnings({"unused", "FieldMayBeFinal"})
    private long ptrEndpointBundle = 0;
    @SuppressWarnings({"unused", "FieldMayBeFinal"})
    private long ptrCallbackReceiver = 0;

    public Endpoint(byte[][] alpns) {
        this(alpns, EMPTY_RELAYS);
    }

    public Endpoint(byte[][] alpns, String[] relays) {
        // The e4all P2P branch is direct-only; never pass relay URLs to native code.
        Native.initEndpointBundle(this, alpns, EMPTY_RELAYS);
    }

    public Runnable pollCallbackLoop() {
        return Native.pollEndpointBundle(this);
    }

    public String address() {
        return Native.addrEndpointBundle(this);
    }

    public void watchAddress(Resolvable<String> resolvable) {
        Native.watchAddrEndpointBundle(this, resolvable);
    }

    public CompletableFuture<String> waitOnline() {
        CompletableFuture<String> future = new CompletableFuture<>();
        Native.onlineEndpointBundle(this, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<CompletableFuture<Connection>> accept() {
        CompletableFuture<Connection> future = new CompletableFuture<>();
        CompletableFuture<Void> preFuture = new CompletableFuture<>();
        Native.acceptEndpointBundle(this, new CompletableFutureResolvable<>(preFuture), new CompletableFutureResolvable<>(future));
        return preFuture.thenApply(ignored -> future);
    }

    public CompletableFuture<Connection> connect(String address, byte[] alpn) {
        CompletableFuture<Connection> future = new CompletableFuture<>();
        Native.connectEndpointBundle(this, address, alpn, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<Void> closeAsync() {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.closeEndpointBundle(this, new CompletableFutureResolvable<>(future));
        return future;
    }

    @Override
    public void close() {
        Native.freeEndpointBundle(this);
    }

    private static volatile boolean holePunchHooksAvailable = true;

    public boolean supportsHolePunch() {
        return holePunchHooksAvailable;
    }

    public int localPort() {
        if (!holePunchHooksAvailable) return -1;
        try {
            return Native.localPortEndpointBundle(this);
        } catch (UnsatisfiedLinkError error) {
            holePunchHooksAvailable = false;
            return -1;
        }
    }

    public CompletableFuture<String> discoverReflexive(String[] stunServers, int timeoutMs) {
        if (!holePunchHooksAvailable || stunServers == null || stunServers.length == 0) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<String> future = new CompletableFuture<>();
        try {
            Native.discoverReflexiveEndpointBundle(this, stunServers, timeoutMs, new CompletableFutureResolvable<>(future));
        } catch (UnsatisfiedLinkError error) {
            holePunchHooksAvailable = false;
            future.complete(null);
        }
        return future;
    }

    public CompletableFuture<Integer> punchPeers(String[] peerAddresses, long punchAtEpochMs, int durationMs, int intervalMs) {
        if (!holePunchHooksAvailable || peerAddresses == null || peerAddresses.length == 0) {
            return CompletableFuture.completedFuture(0);
        }
        CompletableFuture<Integer> future = new CompletableFuture<>();
        try {
            Native.punchPeersEndpointBundle(this, peerAddresses, punchAtEpochMs, durationMs, intervalMs, new CompletableFutureResolvable<>(future));
        } catch (UnsatisfiedLinkError error) {
            holePunchHooksAvailable = false;
            future.complete(0);
        }
        return future;
    }

    public CompletableFuture<Connection> connectWithCandidates(String address, String[] peerAddresses, byte[] alpn) {
        if (!holePunchHooksAvailable || peerAddresses == null || peerAddresses.length == 0) {
            return connect(address, alpn);
        }
        CompletableFuture<Connection> future = new CompletableFuture<>();
        try {
            Native.connectWithCandidatesEndpointBundle(this, address, peerAddresses, alpn, new CompletableFutureResolvable<>(future));
            return future;
        } catch (UnsatisfiedLinkError error) {
            holePunchHooksAvailable = false;
            return connect(address, alpn);
        }
    }

    public static String sanitizeTicket(String ticket) {
        return Native.sanitizeTicket(ticket);
    }
}
