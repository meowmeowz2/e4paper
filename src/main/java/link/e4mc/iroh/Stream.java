package link.e4mc.iroh;
import java.util.concurrent.CompletableFuture;
public final class Stream implements AutoCloseable {
    @SuppressWarnings("unused") private long ptrIrohStream;
    private Stream() {}
    public CompletableFuture<byte[]> read(long maxBytes) {
        CompletableFuture<byte[]> future = new CompletableFuture<>();
        Native.readIrohStreamByteArray(this, maxBytes, new CompletableFutureResolvable<>(future));
        return future;
    }
    public CompletableFuture<Void> write(byte[] bytes, int length) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.writeIrohStreamByteArray(this, bytes, 0, length, new CompletableFutureResolvable<>(future));
        return future;
    }
    @Override public void close() { Native.freeIrohStream(this); }
}
