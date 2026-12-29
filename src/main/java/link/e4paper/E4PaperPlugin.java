package link.e4paper;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Arrays;

public final class E4PaperPlugin extends JavaPlugin implements PluginMessageListener, Listener {
    public static final String VOICE_CHANNEL = "e4paper:voice";
    private static final byte RELAY_HANDSHAKE = 3;
    private RelaySession relaySession;
    // Keep optional SVC API types out of this class's signatures so e4paper
    // still loads normally when Simple Voice Chat is not installed.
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

        if (getConfig().getBoolean("host-enabled", true)
                && getConfig().getBoolean("auto-start", true)) {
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

    /**
     * RelayStreamBridge opens the backend Minecraft connection from this
     * server itself. Such players arrive from a local interface; ordinary
     * direct connections arrive from a remote address. Only advertise relay
     * voice transport to the former.
     */
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!isLocalConnection(player)) return;

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) return;
            player.sendPluginMessage(this, VOICE_CHANNEL, withVarIntLength(new byte[]{RELAY_HANDSHAKE}));
            getLogger().fine("Advertised e4paper voice relay transport to " + player.getName() + ".");
        }, 2L);
    }

    private boolean isLocalConnection(Player player) {
        InetSocketAddress remote = player.getAddress();
        if (remote == null || remote.getAddress() == null) return false;
        InetAddress address = remote.getAddress();
        if (address.isLoopbackAddress()) return true;
        try {
            return NetworkInterface.getByInetAddress(address) != null;
        } catch (SocketException ignored) {
            return false;
        }
    }

    private static byte[] withVarIntLength(byte[] body) {
        byte[] framed = new byte[body.length + 5];
        int value = body.length;
        int index = 0;
        while ((value & ~0x7f) != 0) {
            framed[index++] = (byte) ((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        framed[index++] = (byte) value;
        return Arrays.copyOf(framed, index + body.length) {{
            System.arraycopy(body, 0, this, index, body.length);
        }};
    }

    @Override
    public void onDisable() {
        Object integration = voicechatPlugin;
        voicechatPlugin = null;
        if (integration != null) {
            try {
                integration.getClass().getMethod("shutdown").invoke(integration);
            } catch (ReflectiveOperationException error) {
                getLogger().warning("Could not shut down SVC integration cleanly: " + error.getMessage());
            }
        }
        voicechatSocket = null;
        getServer().getMessenger().unregisterIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, VOICE_CHANNEL);
        PlayerJoinEvent.getHandlerList().unregister(this);
        stopTunnel();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!VOICE_CHANNEL.equals(channel) || message == null) return;
        // Fabric's StreamCodec writes byte arrays with a VarInt length prefix.
        int[] cursor = {0};
        int length = readVarInt(message, cursor);
        if (length < 1 || length > 8192 || cursor[0] + length != message.length) return;
        byte[] payload = Arrays.copyOfRange(message, cursor[0], cursor[0] + length);
        Object socket = voicechatSocket;
        if (socket != null && payload[0] == 1) {
            try {
                Method receive = socket.getClass().getMethod("receive", Player.class, byte[].class);
                receive.invoke(socket, player, payload);
            } catch (ReflectiveOperationException error) {
                getLogger().fine("Could not pass relayed voice packet to SVC: " + error.getMessage());
            }
        }
    }

    private static int readVarInt(byte[] bytes, int[] cursor) {
        int value = 0;
        int position = 0;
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
    }

    public void clearVoicechatSocket(Object socket) {
        if (voicechatSocket == socket) voicechatSocket = null;
    }

    private void startTunnel(CommandSender sender) {
        if (relaySession != null && relaySession.isRunning()) {
            sender.sendMessage("e4paper: tunnel is already running.");
            return;
        }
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
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("e4paper: " + (relaySession != null ? relaySession.status() : "stopped"));
            return true;
        }
        if (!sender.hasPermission("e4paper.admin")) {
            sender.sendMessage("You do not have permission.");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "start" -> startTunnel(sender);
            case "stop" -> {
                stopTunnel();
                sender.sendMessage("e4paper: stopping relay tunnel.");
            }
            default -> sender.sendMessage("Usage: /e4paper <start|stop|status>");
        }
        return true;
    }

    void onDomainAssigned(String domain) {
        getLogger().info("e4mc relay assigned address: " + domain);
        Bukkit.broadcastMessage("e4paper: public address: " + domain);
    }
}
