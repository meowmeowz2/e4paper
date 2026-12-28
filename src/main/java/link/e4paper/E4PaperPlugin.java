package link.e4paper;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class E4PaperPlugin extends JavaPlugin {
    private RelaySession relaySession;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("e4paper loaded. Source compatibility target: e4all 2.6.1-beta / Paper 1.21.11.");
        getLogger().info("P2P transports are deliberately excluded.");
        if (getConfig().getBoolean("offline-mode.enabled", false) && getServer().getOnlineMode()) {
            getLogger().warning("offline-mode.enabled is set, but Paper is still in online mode. Set online-mode=false in server.properties and restart; Bukkit cannot toggle authentication at runtime.");
        }
        if (getConfig().getBoolean("host-enabled", true)
                && getConfig().getBoolean("auto-start", true)) {
            Bukkit.getScheduler().runTask(this, () -> startTunnel(Bukkit.getConsoleSender()));
        }
    }

    @Override
    public void onDisable() {
        stopTunnel();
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
