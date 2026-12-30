package link.e4paper;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public final class E4PaperPlugin extends JavaPlugin implements PluginMessageListener, Listener {
    public static final String VOICE_CHANNEL = "e4paper:voice";
    private static final byte RELAY_HANDSHAKE = 3;
    private final AtomicLong receivedRelayPackets = new AtomicLong();
    private RelaySession relaySession;
    private Object voicechatPlugin;
    private volatile Object voicechatSocket;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, VOICE_CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("e4paper loaded. Source compatibility target: e4all 2.6.1-beta / Paper 1.21.11.");
        getLogger().info("Voice relay uses authenticated Minecraft plugin messages over the e4paper tunnel.");
        if (getConfig().getBoolean("offline-mode.enabled", false) && getServer().getOnlineMode()) {
            getLogger().warning("offline-mode.enabled is set, but Paper is still in online mode. Set online-mode=false in server.properties and restart; Bukkit cannot toggle authentication at runtime.");
        }
        registerOptionalVoicechatIntegration();
        if (getConfig().getBoolean("host-enabled", true) && getConfig().getBoolean("auto-start", true)) {
            Bukkit.getScheduler().runTask(this, () -> startTunnel(Bukkit.getConsoleSender()));
        }
    }

    private void registerOptionalVoicechatIntegration() {
        try {
            Class.forName("de.maxhenkel.voicechat.api.BukkitVoicechatService", false, getClass().getClassLoader());
            Class<?> integrationType = Class.forName("link.e4paper.voice.E4PaperVoicechatPlugin", true, getClass().getClassLoader());
            Object integration = integrationType.getConstructor(E4PaperPlugin.class).newInstance(this);
            integrationType.getMethod("registerWithVoicechat").invoke(integration);
            voicechatPlugin = integration;
        } catch (ClassNotFoundException missing) {
            getLogger().info("Simple Voice Chat was not detected. Install its Paper plugin to enable relayed voice.");
        } catch (ReflectiveOperationException error) {
            getLogger().warning("Could not initialize Simple Voice Chat integration: " + error.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        InetSocketAddress remote = player.getAddress();
        boolean local = isLocalConnection(player);
        getLogger().info("Voice relay join check for " + player.getName() + ": remote=" + remote + ", local=" + local);
        if (!local) return;
        player.sendPluginMessage(this, VOICE_CHANNEL, withVarIntLength(new byte[]{RELAY_HANDSHAKE}));
        getLogger().info("Sent e4paper voice relay handshake to " + player.getName() + ".");
    }

    private boolean isLocalConnection(Player player) {
        InetSocketAddress remote = player.getAddress();
        if (remote == null || remote.getAddress() == null) return false;
        InetAddress address = remote.getAddress();
        if (address.isLoopbackAddress()) return true;
        try { return NetworkInterface.getByInetAddress(address) != null; }
        catch (SocketException ignored) { return false; }
    }

    private static byte[] withVarIntLength(byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 5);
        int value = body.length;
        while ((value & ~0x7f) != 0) { out.write((value & 0x7f) | 0x80); value >>>= 7; }
        out.write(value);
        out.writeBytes(body);
        return out.toByteArray();
    }

    @Override
    public void onDisable() {
        Object integration = voicechatPlugin;
        voicechatPlugin = null;
        if (integration != null) {
            try { integration.getClass().getMethod("shutdown").invoke(integration); }
            catch (ReflectiveOperationException error) { getLogger().warning("Could not shut down SVC integration cleanly: " + error.getMessage()); }
        }
        voicechatSocket = null;
        getServer().getMessenger().unregisterIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, VOICE_CHANNEL);
        stopTunnel();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!VOICE_CHANNEL.equals(channel) || message == null) return;
        int[] cursor = {0};
        int length = readVarInt(message, cursor);
        if (length < 1 || length > 8192 || cursor[0] + length != message.length) {
            getLogger().warning("Rejected malformed e4paper voice payload from " + player.getName() + ": bytes=" + message.length + ", decodedLength=" + length);
            return;
        }
        byte[] payload = Arrays.copyOfRange(message, cursor[0], cursor[0] + length);
        Object socket = voicechatSocket;
        if (socket != null && payload[0] == 1) {
            long count = receivedRelayPackets.incrementAndGet();
            if (count == 1 || count % 100 == 0) getLogger().info("Received " + count + " relayed SVC client packets; latest from " + player.getName() + ".");
            try {
                Method receive = socket.getClass().getMethod("receive", Player.class, byte[].class);
                receive.invoke(socket, player, payload);
            } catch (ReflectiveOperationException error) {
                getLogger().warning("Could not pass relayed voice packet to SVC: " + error.getMessage());
            }
        } else if (payload.length > 0 && payload[0] == 1) {
            getLogger().warning("Received relayed SVC packet but the SVC socket is not active.");
        }
    }

    private static int readVarInt(byte[] bytes, int[] cursor) {
        int value = 0, position = 0;
        while (cursor[0] < bytes.length && position < 35) {
            int current = bytes[cursor[0]++] & 0xff;
            value |= (current & 0x7f) << position;
            if ((current & 0x80) == 0) return value;
            position += 7;
        }
        return -1;
    }

    public void setVoicechatSocket(Object socket) {
        voicechatSocket = socket;
        getLogger().info("e4paper SVC socket is active.");
    }

    public void clearVoicechatSocket(Object socket) {
        if (voicechatSocket == socket) {
            voicechatSocket = null;
            getLogger().info("e4paper SVC socket was closed.");
        }
    }

    private void startTunnel(CommandSender sender) {
        if (relaySession != null && relaySession.isRunning()) { sender.sendMessage("e4paper: tunnel is already running."); return; }
        int port = getConfig().getInt("local-port", 0);
        if (port <= 0) port = getServer().getPort();
        String host = getConfig().getString("local-host", "127.0.0.1");
        relaySession = new RelaySession(this, host, port);
        relaySession.startAsync();
        sender.sendMessage("e4paper: starting relay tunnel to " + host + ":" + port + "...");
    }

    private void stopTunnel() {
        RelaySession current = relaySession;
        relaySession = null;
        if (current != null) current.stop();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("e4paper")) return false;
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) { sender.sendMessage("e4paper: " + (relaySession != null ? relaySession.status() : "stopped")); return true; }
        if (!sender.hasPermission("e4paper.admin")) { sender.sendMessage("You do not have permission."); return true; }
        switch (args[0].toLowerCase()) {
            case "start" -> startTunnel(sender);
            case "stop" -> { stopTunnel(); sender.sendMessage("e4paper: stopping relay tunnel."); }
            default -> sender.sendMessage("Usage: /e4paper <start|stop|status>");
        }
        return true;
    }

    void onDomainAssigned(String domain) {
        getLogger().info("e4mc relay assigned address: " + domain);
        Bukkit.broadcastMessage("e4paper: public address: " + domain);
    }
}