package link.e4paperlogin;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class E4PaperLogin extends JavaPlugin implements Listener {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private final Set<UUID> loggedIn = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> attempts = new ConcurrentHashMap<>();
    private AccountStore store;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            store = new AccountStore(getDataFolder().toPath());
        } catch (Exception error) {
            getLogger().severe("Cannot load account database. Login plugin will disable to protect accounts: " + error.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("Standalone password login enabled. Player UUIDs are not modified.");
    }

    @Override
    public void onDisable() {
        loggedIn.clear();
        attempts.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        loggedIn.remove(uuid);
        attempts.remove(uuid);
        player.sendMessage(message("login-prompt"));
        int timeout = Math.max(10, getConfig().getInt("login-timeout-seconds", 60));
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline() && !loggedIn.contains(uuid) && getConfig().getBoolean("kick-on-timeout", true)) {
                player.kick(message("timeout"));
            }
        }, timeout * 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        loggedIn.remove(uuid);
        attempts.remove(uuid);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (isAuthenticated(event.getPlayer()) || event.getTo() == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            event.setTo(from);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) { if (!isAuthenticated(event.getPlayer())) event.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) { if (!isAuthenticated(event.getPlayer())) event.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) { if (!isAuthenticated(event.getPlayer())) event.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) { if (!isAuthenticated(event.getPlayer())) event.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && !isAuthenticated(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && !isAuthenticated(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && !isAuthenticated(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (!isAuthenticated(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && !isAuthenticated(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && !isAuthenticated(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!isAuthenticated(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (isAuthenticated(player)) return;
        String command = event.getMessage().toLowerCase(java.util.Locale.ROOT).split("\\s+", 2)[0];
        if (!command.equals("/login") && !command.equals("/l")
                && !command.equals("/register") && !command.equals("/reg")) {
            event.setCancelled(true);
            player.sendMessage(message("must-login"));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this command.");
            return true;
        }
        UUID uuid = player.getUniqueId();
        return switch (command.getName().toLowerCase(java.util.Locale.ROOT)) {
            case "register" -> register(player, uuid, args);
            case "login" -> login(player, uuid, args);
            case "changepassword" -> changePassword(player, uuid, args);
            case "logout" -> logout(player, uuid, args);
            default -> false;
        };
    }

    private boolean register(Player player, UUID uuid, String[] args) {
        if (loggedIn.contains(uuid)) { player.sendMessage(message("already-logged-in")); return true; }
        if (store.exists(uuid)) { player.sendMessage(message("already-registered")); return true; }
        if (args.length != 2) { player.sendMessage(ChatColor.YELLOW + "Usage: /register <password> <password>"); return true; }
        if (!args[0].equals(args[1])) { player.sendMessage(message("password-mismatch")); return true; }
        if (!validLength(player, args[0])) return true;
        try {
            store.register(uuid, args[0].toCharArray());
            loggedIn.add(uuid);
            attempts.remove(uuid);
            player.sendMessage(message("register"));
        } catch (Exception error) {
            getLogger().severe("Could not register " + player.getName() + ": " + error.getMessage());
            player.sendMessage(ChatColor.RED + "Registration failed. Please contact an administrator.");
        }
        return true;
    }

    private boolean login(Player player, UUID uuid, String[] args) {
        if (loggedIn.contains(uuid)) { player.sendMessage(message("already-logged-in")); return true; }
        if (!store.exists(uuid)) { player.sendMessage(message("not-registered")); return true; }
        if (args.length != 1) { player.sendMessage(ChatColor.YELLOW + "Usage: /login <password>"); return true; }
        if (store.verify(uuid, args[0].toCharArray())) {
            loggedIn.add(uuid);
            attempts.remove(uuid);
            player.sendMessage(message("login"));
        } else {
            int count = attempts.merge(uuid, 1, Integer::sum);
            int max = Math.max(1, getConfig().getInt("maximum-login-attempts", 5));
            if (count >= max) player.kick(message("too-many-attempts"));
            else player.sendMessage(message("incorrect-password"));
        }
        return true;
    }

    private boolean changePassword(Player player, UUID uuid, String[] args) {
        if (!isAuthenticated(player)) { player.sendMessage(message("must-login")); return true; }
        if (args.length != 2) { player.sendMessage(ChatColor.YELLOW + "Usage: /changepassword <old> <new>"); return true; }
        if (!store.verify(uuid, args[0].toCharArray())) { player.sendMessage(message("incorrect-password")); return true; }
        if (!validLength(player, args[1])) return true;
        try {
            store.changePassword(uuid, args[1].toCharArray());
            player.sendMessage(message("changed-password"));
        } catch (Exception error) {
            getLogger().severe("Could not change password for " + player.getName() + ": " + error.getMessage());
            player.sendMessage(ChatColor.RED + "Password change failed.");
        }
        return true;
    }

    private boolean logout(Player player, UUID uuid, String[] args) {
        if (!isAuthenticated(player)) { player.sendMessage(message("must-login")); return true; }
        loggedIn.remove(uuid);
        player.sendMessage(message("logged-out"));
        return true;
    }

    private boolean validLength(Player player, String password) {
        int min = Math.max(8, getConfig().getInt("minimum-password-length", 8));
        int max = Math.min(128, Math.max(min, getConfig().getInt("maximum-password-length", 128)));
        if (password.length() < min || password.length() > max) {
            player.sendMessage(LEGACY.deserialize(messageText("password-length")
                    .replace("%min%", Integer.toString(min))
                    .replace("%max%", Integer.toString(max))));
            return false;
        }
        return true;
    }

    private boolean isAuthenticated(Player player) {
        return loggedIn.contains(player.getUniqueId());
    }

    private String messageText(String key) {
        return getConfig().getString("messages." + key, "&cAuthentication required.");
    }

    private Component message(String key) {
        return LEGACY.deserialize(messageText(key));
    }
}
