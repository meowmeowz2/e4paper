package link.e4paper.voice;

import de.maxhenkel.voicechat.api.RawUdpPacket;
import de.maxhenkel.voicechat.api.VoicechatSocket;
import link.e4paper.E4PaperPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Replaces SVC's UDP socket on Paper. Voice packets are carried over the
 * authenticated Minecraft plugin-message connection, which itself travels
 * through e4paper's existing QUIC relay stream.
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
    public void receive(Player player, byte[] message) {
        if (closed.get() || message.length < 2 || message[0] != CLIENT_TO_SERVER) return;
        byte[] data = java.util.Arrays.copyOfRange(message, 1, message.length);
        if (data.length == 0 || data.length > 8192) return;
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
        if (data == null || data.length == 0 || data.length > 8192) return;
        UUID playerId = playerAddress.playerId();
        byte[] message = new byte[data.length + 1];
        message[0] = SERVER_TO_CLIENT;
        System.arraycopy(data, 0, message, 1, data.length);
        Runnable send = () -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                player.sendPluginMessage(plugin, E4PaperPlugin.VOICE_CHANNEL, message);
            }
        };
        if (Bukkit.isPrimaryThread()) send.run();
        else Bukkit.getScheduler().runTask(plugin, send);
    }

    @Override
    public int getLocalPort() {
        return localPort;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        plugin.clearVoicechatSocket(this);
        incoming.clear();
        incoming.offer(POISON);
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    private record Packet(byte[] data, long timestamp, SocketAddress address) implements RawUdpPacket {
        @Override public byte[] getData() { return data; }
        @Override public long getTimestamp() { return timestamp; }
        @Override public SocketAddress getSocketAddress() { return address; }
    }

    public record RelayPlayerAddress(UUID playerId) extends SocketAddress {
        private static final long serialVersionUID = 1L;
    }
}
