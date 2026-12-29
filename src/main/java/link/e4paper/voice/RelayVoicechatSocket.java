package link.e4paper.voice;

import de.maxhenkel.voicechat.api.RawUdpPacket;
import de.maxhenkel.voicechat.api.VoicechatSocket;
import link.e4paper.E4PaperPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Replaces SVC's UDP socket on Paper. Voice packets travel over the
 * authenticated Minecraft plugin-message connection, which is carried by
 * e4paper's existing QUIC relay stream.
 */
public final class RelayVoicechatSocket implements VoicechatSocket {
    private static final int MAX_QUEUE = 512;
    private static final byte CLIENT_TO_SERVER = 1;
    private static final byte SERVER_TO_CLIENT = 2;
    private static final RawUdpPacket POISON = new Packet(new byte[0], 0, new RelayPlayerAddress(new UUID(0, 0)));

    private final E4PaperPlugin plugin;
    private final BlockingQueue<RawUdpPacket> incoming = new ArrayBlockingQueue<>(MAX_QUEUE);
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile int localPort;

    public RelayVoicechatSocket(E4PaperPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void open(int port, String bindAddress) {
        localPort = port;
        plugin.setVoicechatSocket(this);
        plugin.getLogger().info("SVC relay socket opened (virtual port " + port + ").");
    }

    /** Called by the plugin-message listener on the Paper server thread. */
    public void receive(Player player, byte[] payload) {
        if (closed.get() || payload.length < 2 || payload[0] != CLIENT_TO_SERVER) return;
        byte[] data = java.util.Arrays.copyOfRange(payload, 1, payload.length);
        if (data.length == 0 || data.length > 8191) return;
        incoming.offer(new Packet(data, System.currentTimeMillis(), new RelayPlayerAddress(player.getUniqueId())));
    }

    @Override
    public RawUdpPacket read() throws Exception {
        RawUdpPacket packet = incoming.take();
        if (packet == POISON || closed.get()) throw new IOException("e4paper voice socket closed");
        return packet;
    }

    @Override
    public void send(byte[] data, SocketAddress address) {
        if (closed.get() || !(address instanceof RelayPlayerAddress playerAddress)) return;
        if (data == null || data.length == 0 || data.length > 8191) return;
        byte[] body = new byte[data.length + 1];
        body[0] = SERVER_TO_CLIENT;
        System.arraycopy(data, 0, body, 1, data.length);
        byte[] message = withVarIntLength(body);
        UUID playerId = playerAddress.playerId();
        Runnable send = () -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                player.sendPluginMessage(plugin, E4PaperPlugin.VOICE_CHANNEL, message);
            }
        };
        if (Bukkit.isPrimaryThread()) send.run();
        else Bukkit.getScheduler().runTask(plugin, send);
    }

    private static byte[] withVarIntLength(byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 5);
        int value = body.length;
        while ((value & ~0x7f) != 0) {
            out.write((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.write(value);
        out.writeBytes(body);
        return out.toByteArray();
    }

    @Override public int getLocalPort() { return localPort; }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        plugin.clearVoicechatSocket(this);
        incoming.clear();
        incoming.offer(POISON);
    }

    @Override public boolean isClosed() { return closed.get(); }

    private record Packet(byte[] data, long timestamp, SocketAddress address) implements RawUdpPacket {
        @Override public byte[] getData() { return data; }
        @Override public long getTimestamp() { return timestamp; }
        @Override public SocketAddress getSocketAddress() { return address; }
    }

    public static final class RelayPlayerAddress extends SocketAddress {
        private static final long serialVersionUID = 1L;
        private final UUID playerId;

        public RelayPlayerAddress(UUID playerId) {
            this.playerId = playerId;
        }

        public UUID playerId() {
            return playerId;
        }
    }
}
