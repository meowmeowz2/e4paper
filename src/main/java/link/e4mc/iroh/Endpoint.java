package link.e4mc.iroh;
import java.util.concurrent.CompletableFuture;
public final class Endpoint implements AutoCloseable {
    private static final String[] NO_RELAYS = new String[0];
    @SuppressWarnings("unused") private long ptrEndpointBundle;
    @SuppressWarnings("unused") private long ptrCallbackReceiver;
    public Endpoint(byte[][] alpns) { Native.initEndpointBundle(this, alpns, NO_RELAYS); }
    public Runnable pollCallbackLoop() { return Native.pollEndpointBundle(this); }
    public String address() { return Native.addrEndpointBundle(this); }
    public void watchAddress(Resolvable<String> resolvable) { Native.watchAddrEndpointBundle(this, resolvable); }
    public CompletableFuture<String> waitOnline() {
        CompletableFuture<String> future = new CompletableFuture<>();
        Native.onlineEndpointBundle(this, new CompletableFutureResolvable<>(future));
        return future;
    }
    public CompletableFuture<CompletableFuture<Connection>> accept() {
        CompletableFuture<Connection> connection = new CompletableFuture<>();
        CompletableFuture<Void> ready = new CompletableFuture<>();
        Native.acceptEndpointBundle(this, new CompletableFutureResolvable<>(ready), new CompletableFutureResolvable<>(connection));
        return ready.thenApply(ignored -> connection);
    }
    public CompletableFuture<Void> closeAsync() {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.closeEndpointBundle(this, new CompletableFutureResolvable<>(future));
        return future;
    }
    public static String sanitizeTicket(String ticket) { return Native.sanitizeTicket(ticket); }
    @Override public void close() { Native.freeEndpointBundle(this); }
}
