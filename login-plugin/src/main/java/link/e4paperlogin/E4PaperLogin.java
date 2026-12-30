package link.e4paperlogin;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private final Set<UUID> loggedIn = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> attempts = new ConcurrentHashMap<>();
    private final Map<UUID, PendingInput> pending = new ConcurrentHashMap<>();
    private AccountStore store;

    private enum InputStage { LOGIN, REGISTER_FIRST, REGISTER_CONFIRM, CHANGE_OLD, CHANGE_NEW }

    private static final class PendingInput {
        private InputStage stage;
        private String firstPassword;
        private PendingInput(InputStage stage) { this.stage = stage; }
    }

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
        getLogger().info("Standalone password login enabled. Passwords are entered in private prompts, not command arguments.");
    }

    @Override
    public void onDisable() {
        loggedIn.clear();
        attempts.clear();
        pending.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        loggedIn.remove(uuid);
        attempts.remove(uuid);
        pending.remove(uuid);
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
        pending.remove(uuid);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (isAuthenticated(event.getPlayer()) || event.getTo() == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) event.setTo(from);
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
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (isAuthenticated(player)) return;

        event.setCancelled(true);
        PendingInput input = pending.get(uuid);
        if (input == null) return;

        String supplied = PLAIN.serialize(event.message());
        Bukkit.getScheduler().runTask(this, () -> handlePasswordInput(player, uuid, supplied));
    }

    private void handlePasswordInput(Player player, UUID uuid, String supplied) {
        PendingInput input = pending.get(uuid);
        if (input == null || !player.isOnline() || isAuthenticated(player)) return;
        if (supplied.isEmpty() || supplied.length() > 128) {
            pending.remove(uuid);
            player.sendMessage(ChatColor.RED + "Password input was empty or too long. Start again.");
            return;
        }

        try {
            switch (input.stage) {
                case LOGIN -> {
                    pending.remove(uuid);
                    if (store.verify(uuid, supplied.toCharArray())) {
                        loggedIn.add(uuid);
                        attempts.remove(uuid);
                        player.sendMessage(message("login"));
                    } else {
                        int count = attempts.merge(uuid, 1, Integer::sum);
                        int max = Math.max(1, getConfig().getInt("maximum-login-attempts", 5));
                        if (count >= max) player.kick(message("too-many-attempts"));
                        else player.sendMessage(message("incorrect-password"));
                    }
                }
                case REGISTER_FIRST -> {
                    if (!validLength(player, supplied)) { pending.remove(uuid); return; }
                    input.firstPassword = supplied;
                    input.stage = InputStage.REGISTER_CONFIRM;
                    player.sendMessage(ChatColor.YELLOW + "Type the same password again in chat to confirm.");
                }
                case REGISTER_CONFIRM -> {
                    if (!supplied.equals(input.firstPassword)) {
                        pending.remove(uuid);
                        player.sendMessage(message("password-mismatch"));
                        return;
                    }
                    store.register(uuid, supplied.toCharArray());
                    pending.remove(uuid);
                    loggedIn.add(uuid);
                    attempts.remove(uuid);
                    player.sendMessage(message("register"));
                }
                case CHANGE_OLD -> {
                    if (!store.verify(uuid, supplied.toCharArray())) {
                        pending.remove(uuid);
                        player.sendMessage(message("incorrect-password"));
                        return;
                    }
                    input.firstPassword = supplied;
                    input.stage = InputStage.CHANGE_NEW;
                    player.sendMessage(ChatColor.YELLOW + "Type your new password in chat.");
                }
                case CHANGE_NEW -> {
                    if (!validLength(player, supplied)) { pending.remove(uuid); return; }
                    store.changePassword(uuid, supplied.toCharArray());
                    pending.remove(uuid);
                    player.sendMessage(message("changed-password"));
                }
            }
        } catch (Exception error) {
            pending.remove(uuid);
            getLogger().severe("Authentication operation failed for " + player.getName() + ": " + error.getMessage());
            player.sendMessage(ChatColor.RED + "Authentication operation failed. Please contact an administrator.");
        } finally {
            input.firstPassword = null;
            supplied = null;
        }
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
        if (args.length != 0) {
            player.sendMessage(ChatColor.RED + "For privacy, passwords are no longer accepted as command arguments. Use the command without arguments and enter the password in chat.");
            return true;
        }
        return switch (command.getName().toLowerCase(java.util.Locale.ROOT)) {
            case "register" -> beginRegister(player, uuid);
            case "login" -> beginLogin(player, uuid);
            case "changepassword" -> beginChangePassword(player, uuid);
            case "logout" -> logout(player, uuid);
            default -> false;
        };
    }

    private boolean beginRegister(Player player, UUID uuid) {
        if (loggedIn.contains(uuid)) { player.sendMessage(message("already-logged-in")); return true; }
        if (store.exists(uuid)) { player.sendMessage(message("already-registered")); return true; }
        pending.put(uuid, new PendingInput(InputStage.REGISTER_FIRST));
        player.sendMessage(ChatColor.YELLOW + "Type your new password in chat. It will be hidden from public chat.");
        return true;
    }

    private boolean beginLogin(Player player, UUID uuid) {
        if (loggedIn.contains(uuid)) { player.sendMessage(message("already-logged-in")); return true; }
        if (!store.exists(uuid)) { player.sendMessage(message("not-registered")); return true; }
        pending.put(uuid, new PendingInput(InputStage.LOGIN));
        player.sendMessage(ChatColor.YELLOW + "Type your password in chat. It will be hidden from public chat.");
        return true;
    }

    private boolean beginChangePassword(Player player, UUID uuid) {
        if (!isAuthenticated(player)) { player.sendMessage(message("must-login")); return true; }
        pending.put(uuid, new PendingInput(InputStage.CHANGE_OLD));
        player.sendMessage(ChatColor.YELLOW + "Type your current password in chat.");
        return true;
    }

    private boolean logout(Player player, UUID uuid) {
        if (!isAuthenticated(player)) { player.sendMessage(message("must-login")); return true; }
        pending.remove(uuid);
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

    private boolean isAuthenticated(Player player) { return loggedIn.contains(player.getUniqueId()); }

    private String messageText(String key) {
        return getConfig().getString("messages." + key, "&cAuthentication required.");
    }

    private Component message(String key) { return LEGACY.deserialize(messageText(key)); }
}
