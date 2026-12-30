package link.e4mc.iroh;
import java.util.concurrent.CompletableFuture;
public final class Connection implements AutoCloseable {
    @SuppressWarnings("unused") private long ptrIrohConnection;
    private Connection() {}
    public CompletableFuture<Stream> acceptBi() {
        CompletableFuture<Stream> future = new CompletableFuture<>();
        Native.acceptBiIrohConnection(this, new CompletableFutureResolvable<>(future));
        return future;
    }
    @Override public void close() { Native.closeIrohConnection(this, 0, new byte[0]); }
}
