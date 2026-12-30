package link.e4mc.iroh;

import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;

public final class Stream implements AutoCloseable {
    @SuppressWarnings({"unused", "FieldMayBeFinal"})
    private long ptrIrohStream = 0;

    private Stream() {}

    public CompletableFuture<Long> readIrohStreamByteBuffer(ByteBuffer buffer, long offset, long maxLength) {
        CompletableFuture<Long> future = new CompletableFuture<>();
        Native.readIrohStreamByteBuffer(this, buffer, offset, maxLength, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<byte[]> readIrohStreamByteArray(long maxLength) {
        CompletableFuture<byte[]> future = new CompletableFuture<>();
        Native.readIrohStreamByteArray(this, maxLength, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<Void> writeIrohStreamByteBuffer(ByteBuffer buffer, long offset, long length) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.writeIrohStreamByteBuffer(this, buffer, offset, length, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<Void> writeIrohStreamByteArray(byte[] array, long offset, long length) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Native.writeIrohStreamByteArray(this, array, offset, length, new CompletableFutureResolvable<>(future));
        return future;
    }

    public CompletableFuture<byte[]> read(long maxBytes) {
        return readIrohStreamByteArray(maxBytes);
    }

    public CompletableFuture<Void> write(byte[] bytes, int length) {
        return writeIrohStreamByteArray(bytes, 0, length);
    }

    @Override
    public void close() {
        Native.freeIrohStream(this);
    }
}
