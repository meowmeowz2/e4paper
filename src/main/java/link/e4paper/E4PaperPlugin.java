package link.e4paper;

import link.e4paper.p2p.P2PHostSession;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class E4PaperPlugin extends JavaPlugin {
    private volatile P2PHostSession p2pSession;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("e4paper P2P host loaded. Client compatibility target: e4all Fabric 1.21.11.");
        if (getConfig().getBoolean("host-enabled", true)
                && getConfig().getBoolean("auto-start", true)) {
            Bukkit.getScheduler().runTask(this, () -> startP2P(Bukkit.getConsoleSender()));
        }
    }

    @Override
    public void onDisable() {
        stopP2P();
    }

    public void onP2PCodeAssigned(String code) {
        if (code == null || code.isBlank()) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!isEnabled()) return;
            getLogger().info("e4all P2P connection code: " + code);
            Bukkit.broadcastMessage("e4paper P2P address: " + code);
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
                if (current.connectionCode() != null) sender.sendMessage("Join code: " + current.connectionCode());
            }
            return true;
        }
        if (!sender.hasPermission("e4paper.admin")) {
            sender.sendMessage("You do not have permission.");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "start" -> startP2P(sender);
            case "stop" -> {
                stopP2P();
                sender.sendMessage("e4paper: stopping P2P host.");
            }
            default -> sender.sendMessage("Usage: /e4paper <start|stop|status>");
        }
        return true;
    }
}
