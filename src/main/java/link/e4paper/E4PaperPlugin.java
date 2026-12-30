package link.e4paper;

import link.e4paper.p2p.P2PHostSession;
import link.e4paper.p2p.ShortInviteManager;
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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public final class E4PaperPlugin extends JavaPlugin implements PluginMessageListener, Listener {
    public static final String VOICE_CHANNEL = "e4paper:voice";
    private static final byte P2P_HANDSHAKE = 3;
    private final AtomicLong receivedP2PPackets = new AtomicLong();
    private volatile P2PHostSession p2pSession;
    private volatile ShortInviteManager shortInviteManager;
    private Object voicechatPlugin;
    private volatile Object voicechatSocket;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, VOICE_CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("e4paper P2P host loaded. Client compatibility target: e4all Fabric 1.21.11.");
        shortInviteManager = new ShortInviteManager(this);
        getLogger().info("SVC packets from e4all P2P clients use authenticated Minecraft plugin messages over the Iroh tunnel.");
        registerOptionalVoicechatIntegration();
        if (getConfig().getBoolean("host-enabled", true)
                && getConfig().getBoolean("auto-start", true)) {
            Bukkit.getScheduler().runTask(this, () -> startP2P(Bukkit.getConsoleSender()));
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
            getLogger().info("Simple Voice Chat was not detected. Install its Paper plugin to enable P2P voice transport.");
        } catch (ReflectiveOperationException error) {
            getLogger().warning("Could not initialize Simple Voice Chat integration: " + error.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        InetSocketAddress remote = player.getAddress();
        boolean local = isLocalConnection(player);
        getLogger().info("P2P voice join check for " + player.getName() + ": remote=" + remote + ", local=" + local);
        // P2PHostSession bridges the Iroh stream to the local Paper TCP listener,
        // so remote e4all players are intentionally seen as loopback connections.
        if (!local) return;
        player.sendPluginMessage(this, VOICE_CHANNEL, withVarIntLength(new byte[]{P2P_HANDSHAKE}));
        getLogger().info("Sent e4paper P2P voice handshake to " + player.getName() + ".");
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
        ShortInviteManager inviteManager = shortInviteManager;
        shortInviteManager = null;
        if (inviteManager != null) inviteManager.shutdown();
        getServer().getMessenger().unregisterIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, VOICE_CHANNEL);
        stopP2P();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!VOICE_CHANNEL.equals(channel) || message == null) return;
        int[] cursor = {0};
        int length = readVarInt(message, cursor);
        if (length < 1 || length > 8192 || cursor[0] + length != message.length) {
            getLogger().warning("Rejected malformed e4paper voice payload from " + player.getName()
                    + ": bytes=" + message.length + ", decodedLength=" + length);
            return;
        }
        byte[] payload = Arrays.copyOfRange(message, cursor[0], cursor[0] + length);
        Object socket = voicechatSocket;
        if (socket != null && payload[0] == 1) {
            long count = receivedP2PPackets.incrementAndGet();
            if (count == 1 || count % 100 == 0) {
                getLogger().info("Received " + count + " P2P SVC client packets; latest from " + player.getName() + ".");
            }
            try {
                socket.getClass().getMethod("receive", Player.class, byte[].class).invoke(socket, player, payload);
            } catch (ReflectiveOperationException error) {
                getLogger().warning("Could not pass P2P voice packet to SVC: " + error.getMessage());
            }
        } else if (payload[0] == 1) {
            getLogger().warning("Received P2P SVC packet but the SVC socket is not active.");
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
        getLogger().info("e4paper P2P SVC socket is active.");
    }

    public void clearVoicechatSocket(Object socket) {
        if (voicechatSocket == socket) {
            voicechatSocket = null;
            getLogger().info("e4paper P2P SVC socket was closed.");
        }
    }

    public void onP2PCodeAssigned(String code) {
        if (code == null || code.isBlank()) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!isEnabled()) return;
            getLogger().info("e4all P2P long connection code: " + code);
            Bukkit.broadcastMessage("e4paper P2P long connection code: " + code);
            ShortInviteManager inviteManager = shortInviteManager;
            if (inviteManager != null && getConfig().getBoolean("short-codes-enabled", true)) {
                inviteManager.publish(code);
            }
        });
    }

    private synchronized void startP2P(CommandSender sender) {
        if (p2pSession != null && p2pSession.isRunning()) {
            sender.sendMessage("e4paper: P2P host is already running.");
            return;
        }
        int port = getConfig().getInt("local-port", 0);
        if (port <= 0) port = getServer().getPort();
        String host = getConfig().getString("local-host", "127.0.0.1");

        P2PHostSession session = new P2PHostSession(this, host, port);
        p2pSession = session;
        sender.sendMessage("e4paper: starting e4all P2P host...");
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                session.start();
                sender.sendMessage("e4paper: P2P host started; waiting for e4all clients.");
            } catch (Throwable error) {
                if (p2pSession == session) p2pSession = null;
                session.stop();
                getLogger().severe("Could not start e4all P2P host: " + error.getMessage());
                sender.sendMessage("e4paper: P2P startup failed: " + error.getMessage());
            }
        });
    }

    private synchronized void stopP2P() {
        P2PHostSession current = p2pSession;
        p2pSession = null;
        if (current != null) current.stop();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("e4paper")) return false;
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            P2PHostSession current = p2pSession;
            if (current == null || !current.isRunning()) {
                sender.sendMessage("e4paper: P2P host is stopped.");
            } else {
                sender.sendMessage("e4paper: P2P host is running.");
                if (current.connectionCode() != null) sender.sendMessage("Long connection code: " + current.connectionCode());
                ShortInviteManager inviteManager = shortInviteManager;
                if (inviteManager != null && inviteManager.code() != null) {
                    sender.sendMessage("30-day short join code: " + inviteManager.code());
                }
            }
            return true;
        }
        if (!sender.hasPermission("e4paper.admin")) {
            sender.sendMessage("You do not have permission.");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "start" -> startP2P(sender);
            case "code", "invite" -> {
                ShortInviteManager inviteManager = shortInviteManager;
                if (inviteManager != null && inviteManager.code() != null) {
                    sender.sendMessage("30-day short join code: " + inviteManager.code());
                } else {
                    sender.sendMessage("e4paper: short join code is not ready yet; use the long connection code for now.");
                }
            }
            case "stop" -> {
                stopP2P();
                sender.sendMessage("e4paper: stopping P2P host.");
            }
            default -> sender.sendMessage("Usage: /e4paper <start|stop|status|code>");
        }
        return true;
    }
}
