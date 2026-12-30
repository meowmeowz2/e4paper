package link.e4mc.iroh;

import java.nio.ByteBuffer;

public final class Native {
    static {
        String path = System.getProperty("link.e4paper.p2p.native_path");
        if (path == null || path.isBlank()) {
            throw new UnsatisfiedLinkError("e4paper P2P native library has not been prepared");
        }
        System.load(path);
    }

    private Native() {}

    static native Object resolveDeferredInitializer(DeferredInitializer<?> deferredInitializer);
    static native void initEndpointBundle(Endpoint endpoint, byte[][] alpns, String[] relays);
    static native void freeEndpointBundle(Endpoint endpoint);
    static native Runnable pollEndpointBundle(Endpoint endpoint);
    static native String addrEndpointBundle(Endpoint endpoint);
    static native void watchAddrEndpointBundle(Endpoint endpoint, Resolvable<String> future);
    static native void onlineEndpointBundle(Endpoint endpoint, Resolvable<String> future);
    static native void closeEndpointBundle(Endpoint endpoint, Resolvable<Void> future);
    static native void acceptEndpointBundle(Endpoint endpoint, Resolvable<Void> preFuture, Resolvable<Connection> future);
    static native void connectEndpointBundle(Endpoint endpoint, String addr, byte[] alpn, Resolvable<Connection> future);
    static native void closeIrohConnection(Connection connection, long code, byte[] reason);
    static native String addrIrohConnection(Connection connection);
    static native byte[] exportKeyingMaterialIrohConnection(Connection connection, byte[] label, byte[] context, int length);
    static native void acceptBiIrohConnection(Connection connection, Resolvable<Stream> future);
    static native void acceptUniIrohConnection(Connection connection, Resolvable<Stream> future);
    static native void openBiIrohConnection(Connection connection, Resolvable<Stream> future);
    static native void openUniIrohConnection(Connection connection, Resolvable<Stream> future);
    static native void readIrohStreamByteBuffer(Stream stream, ByteBuffer buffer, long offset, long maxlen, Resolvable<Long> future);
    static native void readIrohStreamByteArray(Stream stream, long maxlen, Resolvable<byte[]> future);
    static native void writeIrohStreamByteBuffer(Stream stream, ByteBuffer buffer, long offset, long len, Resolvable<Void> future);
    static native void writeIrohStreamByteArray(Stream stream, byte[] array, long offset, long len, Resolvable<Void> future);
    static native void freeIrohStream(Stream stream);
    static native String sanitizeTicket(String ticket);
    static native String debugInfo(Connection connection);
    static native int localPortEndpointBundle(Endpoint endpoint);
    static native void discoverReflexiveEndpointBundle(Endpoint endpoint, String[] stunServers, int timeoutMs, Resolvable<String> future);
    static native void punchPeersEndpointBundle(Endpoint endpoint, String[] peerAddrs, long punchAtEpochMs, int durationMs, int intervalMs, Resolvable<Integer> future);
    static native void connectWithCandidatesEndpointBundle(Endpoint endpoint, String addr, String[] peerAddrs, byte[] alpn, Resolvable<Connection> future);
}
