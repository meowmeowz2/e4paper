package link.e4paper.p2p;

import java.util.concurrent.CompletableFuture;

final class Connection implements AutoCloseable {
    @SuppressWarnings("unused") private long ptrIrohConnection;

    private Connection() {}

    CompletableFuture<Stream> acceptBi() {
        CompletableFuture<Stream> future = new CompletableFuture<>();
        Native.acceptBiIrohConnection(this, new CompletableFutureResolvable<>(future));
        return future;
    }

    @Override public void close() { Native.closeIrohConnection(this, 0, new byte[0]); }
}
