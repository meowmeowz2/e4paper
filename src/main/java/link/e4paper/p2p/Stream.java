package link.e4paper.p2p;

import java.util.concurrent.CompletableFuture;

final class Stream implements AutoCloseable {
    @SuppressWarnings("unused") private long ptrIrohStream;

    private Stream() {}

    CompletableFuture<byte[]> read(long maxBytes) {
        CompletableFuture<byte[]> future = new CompletableFuture<>();
        Native.readIrohStreamByteArray(this, maxBytes, new CompletableFutureResolvable<>(future));
        return future;
    }

    CompletableFuture<Void> write(byte[] bytes, int length) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.writeIrohStreamByteArray(this, bytes, 0, length, new CompletableFutureResolvable<>(future));
        return future;
    }

    @Override public void close() { Native.closeIrohStream(this); }
}
