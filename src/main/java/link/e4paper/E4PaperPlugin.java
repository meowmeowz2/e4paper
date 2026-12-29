package link.e4paper;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import link.e4paper.voice.E4PaperVoicechatPlugin;
import link.e4paper.voice.RelayVoicechatSocket;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

public final class E4PaperPlugin extends JavaPlugin implements PluginMessageListener {
    public static final String VOICE_CHANNEL = "e4paper:voice";
    private RelaySession relaySession;
    private E4PaperVoicechatPlugin voicechatPlugin;
    private volatile RelayVoicechatSocket voicechatSocket;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, VOICE_CHANNEL);

        getLogger().info("e4paper loaded. Source compatibility target: e4all 2.6.1-beta / Paper 1.21.11.");
        getLogger().info("Voice relay uses authenticated Minecraft plugin messages over the e4paper tunnel.");
        if (getConfig().getBoolean("offline-mode.enabled", false) && getServer().getOnlineMode()) {
            getLogger().warning("offline-mode.enabled is set, but Paper is still in online mode. Set online-mode=false in server.properties and restart; Bukkit cannot toggle authentication at runtime.");
        }

        if (getServer().getServicesManager().load(BukkitVoicechatService.class) != null) {
            voicechatPlugin = new E4PaperVoicechatPlugin(this);
            voicechatPlugin.registerWithVoicechat();
        } else {
            getLogger().info("Simple Voice Chat was not detected. Install its Paper plugin to enable relayed voice.");
        }

        if (getConfig().getBoolean("host-enabled", true)
                && getConfig().getBoolean("auto-start", true)) {
            Bukkit.getScheduler().runTask(this, () -> startTunnel(Bukkit.getConsoleSender()));
        }
    }

    @Override
    public void onDisable() {
        if (voicechatPlugin != null) voicechatPlugin.shutdown();
        voicechatSocket = null;
        getServer().getMessenger().unregisterIncomingPluginChannel(this, VOICE_CHANNEL, this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, VOICE_CHANNEL);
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
        RelayVoicechatSocket socket = voicechatSocket;
        if (socket != null && payload[0] == 1) socket.receive(player, payload);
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

    public void setVoicechatSocket(RelayVoicechatSocket socket) {
        voicechatSocket = socket;
    }

    public void clearVoicechatSocket(RelayVoicechatSocket socket) {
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
