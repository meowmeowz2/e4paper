package link.e4paper.voice;

import de.maxhenkel.voicechat.api.RawUdpPacket;
import de.maxhenkel.voicechat.api.VoicechatSocket;
import link.e4paper.E4PaperPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.BindException;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hybrid SVC socket. Ordinary SVC clients continue to use UDP, while
 * e4paper-svc clients send packets over their authenticated Minecraft
 * connection, which is already carried through the e4paper QUIC relay.
 */
public final class RelayVoicechatSocket implements VoicechatSocket {
    private static final int MAX_QUEUE = 512;
    private static final int MAX_PACKET_SIZE = 8192;
    private static final byte CLIENT_TO_SERVER = 1;
    private static final byte SERVER_TO_CLIENT = 2;
    private static final RawUdpPacket POISON =
            new Packet(new byte[0], 0, new RelayPlayerAddress(new UUID(0, 0)));

    private final E4PaperPlugin plugin;
    private final BlockingQueue<RawUdpPacket> incoming = new ArrayBlockingQueue<>(MAX_QUEUE);
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile int localPort;
    private volatile DatagramSocket udpSocket;
    private volatile Thread udpReader;

    public RelayVoicechatSocket(E4PaperPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void open(int port, String bindAddress) throws Exception {
        InetAddress bind = bindAddress == null || bindAddress.isBlank()
                ? null : InetAddress.getByName(bindAddress);
        try {
            udpSocket = new DatagramSocket(port, bind);
        } catch (BindException occupied) {
            plugin.getLogger().warning("SVC UDP port " + port + " is occupied; using an OS-assigned port for normal UDP clients.");
            udpSocket = new DatagramSocket(0, bind);
        }
        localPort = udpSocket.getLocalPort();
        plugin.setVoicechatSocket(this);

        udpReader = new Thread(this::udpReadLoop, "e4paper-svc-udp-reader");
        udpReader.setDaemon(true);
        udpReader.start();
        plugin.getLogger().info("SVC hybrid socket opened on UDP port " + localPort + " plus e4paper relay clients.");
    }

    private void udpReadLoop() {
        byte[] buffer = new byte[MAX_PACKET_SIZE];
        while (!closed.get()) {
            try {
                DatagramPacket datagram = new DatagramPacket(buffer, buffer.length);
                udpSocket.receive(datagram);
                byte[] data = java.util.Arrays.copyOfRange(
                        datagram.getData(), datagram.getOffset(), datagram.getOffset() + datagram.getLength());
                incoming.offer(new Packet(data, System.currentTimeMillis(), datagram.getSocketAddress()));
            } catch (IOException error) {
                if (!closed.get()) plugin.getLogger().warning("SVC UDP receive failed: " + error.getMessage());
                return;
            }
        }
    }

    /** Called by the plugin-message listener on the Paper server thread. */
    public void receive(Player player, byte[] payload) {
        if (closed.get() || payload.length < 2 || payload[0] != CLIENT_TO_SERVER) return;
        byte[] data = java.util.Arrays.copyOfRange(payload, 1, payload.length);
        if (data.length == 0 || data.length >= MAX_PACKET_SIZE) return;
        incoming.offer(new Packet(data, System.currentTimeMillis(), new RelayPlayerAddress(player.getUniqueId())));
    }

    @Override
    public RawUdpPacket read() throws Exception {
        RawUdpPacket packet = incoming.take();
        if (packet == POISON || closed.get()) throw new IOException("e4paper voice socket closed");
        return packet;
    }

    @Override
    public void send(byte[] data, SocketAddress address) throws Exception {
        if (closed.get() || data == null || data.length == 0 || data.length >= MAX_PACKET_SIZE) return;
        if (address instanceof RelayPlayerAddress relayAddress) {
            sendToRelayPlayer(data, relayAddress.playerId());
            return;
        }
        DatagramSocket socket = udpSocket;
        if (socket != null && !socket.isClosed() && address instanceof InetSocketAddress) {
            socket.send(new DatagramPacket(data, data.length, address));
        }
    }

    private void sendToRelayPlayer(byte[] data, UUID playerId) {
        byte[] body = new byte[data.length + 1];
        body[0] = SERVER_TO_CLIENT;
        System.arraycopy(data, 0, body, 1, data.length);
        byte[] message = withVarIntLength(body);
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
        DatagramSocket socket = udpSocket;
        if (socket != null) socket.close();
        Thread reader = udpReader;
        if (reader != null) reader.interrupt();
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

        @Override
        public boolean equals(Object other) {
            return other instanceof RelayPlayerAddress address && playerId.equals(address.playerId);
        }

        @Override
        public int hashCode() {
            return playerId.hashCode();
        }

        @Override
        public String toString() {
            return "RelayPlayerAddress[" + playerId + "]";
        }
    }
}
