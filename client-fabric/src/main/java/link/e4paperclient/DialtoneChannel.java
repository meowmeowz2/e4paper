package link.e4paperclient;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.util.internal.StringUtil;
import link.e4mc.iroh.Connection;
import link.e4mc.iroh.Stream;

import java.io.IOException;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Netty bridge for the same Iroh bidirectional stream used by e4all.
 * Minecraft's normal packet pipeline runs above this channel unchanged.
 */
public final class DialtoneChannel extends AbstractChannel {
    private static final ChannelMetadata METADATA = new ChannelMetadata(false);
    private final ChannelConfig config = new DefaultChannelConfig(this);
    private final AtomicBoolean reading = new AtomicBoolean();
    private final AtomicBoolean writing = new AtomicBoolean();
    private final AtomicBoolean writePending = new AtomicBoolean();
    private volatile IrohTransport transport;
    private volatile GuestJoinCoordinator coordinator;
    private volatile IrohTransport.StreamHandle handle;
    private volatile Connection connection;
    private volatile Stream stream;
    private volatile boolean closed;

    public DialtoneChannel() { super(null); }

    @Override protected AbstractUnsafe newUnsafe() { return new DialtoneUnsafe(); }
    @Override protected boolean isCompatible(EventLoop loop) { return true; }
    @Override protected SocketAddress localAddress0() { return null; }
    @Override protected SocketAddress remoteAddress0() { return connection == null ? null : new DialtoneAddress(connection.peerAddress()); }
    @Override protected void doBind(SocketAddress localAddress) { throw new UnsupportedOperationException(); }
    @Override protected void doDisconnect() { doClose(); }

    @Override protected void doClose() {
        if (closed) return;
        closed = true;
        Stream current = stream;
        stream = null;
        if (current != null) try { current.close(); } catch (Throwable ignored) {}
        IrohTransport.StreamHandle h = handle;
        handle = null;
        if (h != null) h.close();
        GuestJoinCoordinator c = coordinator;
        coordinator = null;
        if (c != null) c.close();
        IrohTransport t = transport;
        transport = null;
        if (t != null) t.close();
        connection = null;
    }

    @Override protected void doBeginRead() {
        Stream current = stream;
        if (closed || current == null || !reading.compareAndSet(false, true)) return;
        current.readIrohStreamByteArray(256 * 1024).whenComplete((bytes, error) ->
                eventLoop().execute(() -> {
                    reading.set(false);
                    if (closed) return;
                    if (error != null || bytes == null || bytes.length == 0) {
                        if (error != null) pipeline().fireExceptionCaught(error);
                        DialtoneChannel.this.close();
                        return;
                    }
                    pipeline().fireChannelRead(Unpooled.wrappedBuffer(bytes));
                    pipeline().fireChannelReadComplete();
                    if (config.isAutoRead()) doBeginRead();
                }));
    }

    @Override protected void doWrite(ChannelOutboundBuffer out) {
        if (!writing.compareAndSet(false, true)) { writePending.set(true); return; }
        writeNext(out);
    }

    private void writeNext(ChannelOutboundBuffer out) {
        Object message = out.current();
        if (message == null) {
            writing.set(false);
            if (writePending.compareAndSet(true, false) && !closed) eventLoop().execute(() -> unsafe().flush());
            return;
        }
        if (!(message instanceof ByteBuf buf)) {
            out.remove(new UnsupportedOperationException("Unsupported e4paper message: " + StringUtil.simpleClassName(message)));
            writeNext(out);
            return;
        }
        if (!buf.isReadable()) { out.remove(); writeNext(out); return; }
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        Stream current = stream;
        if (current == null || closed) {
            out.remove(new IOException("e4paper stream is closed"));
            writing.set(false);
            return;
        }
        current.writeIrohStreamByteArray(bytes, 0, bytes.length).whenComplete((ignored, error) ->
                eventLoop().execute(() -> {
                    if (error != null) {
                        out.remove(error);
                        writing.set(false);
                        pipeline().fireExceptionCaught(error);
                        close();
                    } else {
                        out.remove();
                        writeNext(out);
                    }
                }));
    }

    @Override public ChannelConfig config() { return config; }
    @Override public boolean isOpen() { return !closed; }
    @Override public boolean isActive() { return stream != null && !closed; }
    @Override public ChannelMetadata metadata() { return METADATA; }

    private final class DialtoneUnsafe extends AbstractUnsafe {
        @Override public void connect(SocketAddress remote, SocketAddress local, ChannelPromise promise) {
            if (!promise.setUncancellable() || !ensureOpen(promise)) return;
            if (!(remote instanceof DialtoneAddress address)) {
                promise.tryFailure(new IOException("Expected an e4all Iroh ticket address"));
                return;
            }
            try {
                coordinator = new GuestJoinCoordinator();
                coordinator.connect(address.connectInput).whenComplete((connected, error) ->
                        eventLoop().execute(() -> {
                            if (closed || promise.isDone()) {
                                if (connected != null) connected.close();
                                promise.tryFailure(new java.nio.channels.ClosedChannelException());
                                return;
                            }
                            if (error != null) {
                                promise.tryFailure(new IOException("e4all direct P2P connection failed", error));
                                DialtoneChannel.this.close();
                                return;
                            }
                            handle = connected;
                            connection = connected.connection();
                            stream = connected.stream();
                            pipeline().fireChannelActive();
                            promise.trySuccess();
                            if (config.isAutoRead()) doBeginRead();
                        }));
            } catch (Throwable error) {
                promise.tryFailure(error);
                DialtoneChannel.this.close();
            }
        }
    }
}
