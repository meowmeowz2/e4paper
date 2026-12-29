package link.e4paper.fabric.voice;

import de.maxhenkel.voicechat.api.ClientVoicechatSocket;
import de.maxhenkel.voicechat.api.RawUdpPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RelayClientVoicechatSocket implements ClientVoicechatSocket {
    private static final int MAX_QUEUE = 512;
    private static final RawUdpPacket POISON = new Packet(new byte[0], 0);
    private final BlockingQueue<RawUdpPacket> incoming = new ArrayBlockingQueue<>(MAX_QUEUE);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final SocketAddress syntheticAddress = new InetSocketAddress("127.0.0.1", 24454);

    @Override
    public void open() {
        // The Minecraft connection is the authenticated carrier for voice packets.
    }

    @Override
    public RawUdpPacket read() throws Exception {
        RawUdpPacket packet = incoming.take();
        if (packet == POISON || closed.get()) throw new IOException("e4paper voice socket closed");
        return packet;
    }

    @Override
    public void send(byte[] data, SocketAddress address) {
        if (closed.get() || data == null || data.length == 0 || data.length > 8191) return;
        if (!ClientPlayNetworking.canSend(VoicePayload.TYPE.id())) return;
        byte[] framed = new byte[data.length + 1];
        framed[0] = 1;
        System.arraycopy(data, 0, framed, 1, data.length);
        ClientPlayNetworking.send(new VoicePayload(framed));
    }

    public void receive(byte[] data) {
        if (closed.get() || data == null || data.length == 0 || data.length > 8192) return;
        incoming.offer(new Packet(data, System.currentTimeMillis()));
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        E4PaperVoicechatClientPlugin.clear(this);
        incoming.clear();
        incoming.offer(POISON);
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    private record Packet(byte[] data, long timestamp) implements RawUdpPacket {
        @Override public byte[] getData() { return data; }
        @Override public long getTimestamp() { return timestamp; }
        @Override public SocketAddress getSocketAddress() { return RelayClientVoicechatSocket.thisAddress(); }
    }

    private static SocketAddress thisAddress() {
        return new InetSocketAddress("127.0.0.1", 24454);
    }
}
