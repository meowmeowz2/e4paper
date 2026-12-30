package link.e4paper.p2p;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.scheduler.BukkitTask;
import link.e4paper.E4PaperPlugin;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Publishes the active e4all long ticket as a reusable 30-day short invite.
 * The invite worker stores only the connection ticket and metadata; game traffic
 * continues to travel directly over Iroh P2P.
 */
public final class ShortInviteManager {
    private static final int SAVED_TTL_SECONDS = 30 * 24 * 60 * 60;
    private static final int LEASE_SECONDS = 12 * 60 * 60;
    private static final long HEARTBEAT_TICKS = 6L * 60L * 60L * 20L;

    private final E4PaperPlugin plugin;
    private final String serviceUrl;
    private final Path stateFile;
    private final AtomicBoolean updateInProgress = new AtomicBoolean();
    private volatile String latestTicket;
    private volatile String code;
    private volatile String ownerToken;
    private volatile long expiresAt;
    private volatile BukkitTask heartbeatTask;

    public ShortInviteManager(E4PaperPlugin plugin) {
        this.plugin = plugin;
        this.serviceUrl = plugin.getConfig().getString(
                "invite-code-service-url", "https://e4all-invite-code-worker.e4all.workers.dev")
                .trim().replaceAll("/+$", "");
        this.stateFile = plugin.getDataFolder().toPath().resolve("short-invite.properties");
        loadState();
    }

    public void publish(String ticket) {
        if (ticket == null || !ticket.startsWith("v1_")) return;
        latestTicket = ticket;
        if (serviceUrl.isBlank()) {
            plugin.getLogger().warning("Short invite codes are disabled: invite-code-service-url is empty.");
            return;
        }
        if (updateInProgress.compareAndSet(false, true)) {
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    synchronizeInvite();
                } catch (Exception error) {
                    plugin.getLogger().warning("Could not publish e4all short invite code: " + error.getMessage());
                } finally {
                    updateInProgress.set(false);
                    String latest = latestTicket;
                    if (latest != null && !latest.equals(ticket)) publish(latest);
                }
            });
        }
    }

    private synchronized void synchronizeInvite() throws Exception {
        String ticket = latestTicket;
        if (ticket == null) return;

        if (code != null && ownerToken != null && !ownerToken.isBlank() && expiresAt > System.currentTimeMillis()) {
            try {
                bind(ticket);
                return;
            } catch (HttpFailure failure) {
                if (failure.status != 404 && failure.status != 410) throw failure;
                plugin.getLogger().info("Saved e4all short code expired or no longer exists; creating a replacement.");
                code = null;
                ownerToken = null;
                expiresAt = 0L;
                saveState();
            }
        }

        create(ticket);
    }

    private void create(String ticket) throws Exception {
        String token = randomToken();
        JsonObject body = new JsonObject();
        body.addProperty("invite", ticket);
        body.addProperty("ttlSeconds", SAVED_TTL_SECONDS);
        body.addProperty("mode", "saved");
        body.addProperty("leaseSeconds", LEASE_SECONDS);
        body.addProperty("deleteToken", token);
        JsonObject metadata = new JsonObject();
        metadata.addProperty("motd", plugin.getConfig().getString("short-code-motd", ""));
        metadata.addProperty("protocolVersion", "Minecraft 1.21.11 / Paper");
        metadata.addProperty("passwordRequired", false);
        body.add("metadata", metadata);

        JsonObject response = request("POST", serviceUrl + "/api/v1/codes", body, null);
        String newCode = string(response, "code");
        String returnedToken = string(response, "deleteToken");
        if (newCode == null || returnedToken == null) {
            throw new IllegalStateException("Invite worker response did not include a code and owner token.");
        }
        code = newCode;
        ownerToken = returnedToken;
        expiresAt = number(response, "expiresAt", System.currentTimeMillis() + SAVED_TTL_SECONDS * 1000L);
        saveState();
        announce();
        scheduleHeartbeat();
    }

    private void bind(String ticket) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("invite", ticket);
        body.addProperty("leaseSeconds", LEASE_SECONDS);
        JsonObject metadata = new JsonObject();
        metadata.addProperty("motd", plugin.getConfig().getString("short-code-motd", ""));
        metadata.addProperty("protocolVersion", "Minecraft 1.21.11 / Paper");
        metadata.addProperty("passwordRequired", false);
        body.add("metadata", metadata);

        JsonObject response = request("POST",
                serviceUrl + "/api/v1/codes/" + code + "/session", body, ownerToken);
        expiresAt = number(response, "expiresAt", expiresAt);
        saveState();
        announce();
        scheduleHeartbeat();
    }

    private void heartbeat() {
        String currentCode = code;
        String token = ownerToken;
        if (currentCode == null || token == null || latestTicket == null) return;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("leaseSeconds", LEASE_SECONDS);
            request("POST", serviceUrl + "/api/v1/codes/" + currentCode + "/heartbeat", body, token);
        } catch (Exception error) {
            plugin.getLogger().warning("e4all short-code heartbeat failed: " + error.getMessage());
        }
    }

    private synchronized void scheduleHeartbeat() {
        if (heartbeatTask != null) return;
        heartbeatTask = plugin.getServer().getScheduler().runTaskTimerAsynchronously(
                plugin, this::heartbeat, HEARTBEAT_TICKS, HEARTBEAT_TICKS);
    }

    private void announce() {
        String current = code;
        if (current == null) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!plugin.isEnabled()) return;
            plugin.getLogger().info("e4all 30-day short join code: " + current);
            plugin.getServer().broadcastMessage("e4paper P2P short join code: " + current
                    + " (valid for up to 30 days)");
        });
    }

    private JsonObject request(String method, String url, JsonObject payload, String bearer) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept", "application/json");
        if (bearer != null && !bearer.isBlank()) {
            connection.setRequestProperty("Authorization", "Bearer " + bearer);
        }
        if (payload != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        try {
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 400
                    ? connection.getInputStream() : connection.getErrorStream();
            String text = "";
            if (stream != null) {
                try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    in.transferTo(out);
                    text = out.toString(StandardCharsets.UTF_8);
                }
            }
            if (status < 200 || status >= 300) {
                String message = text.length() > 240 ? text.substring(0, 240) : text;
                throw new HttpFailure(status, "Invite worker HTTP " + status + ": " + message);
            }
            return text.isBlank() ? new JsonObject() : JsonParser.parseString(text).getAsJsonObject();
        } finally {
            connection.disconnect();
        }
    }

    private void loadState() {
        if (!Files.isRegularFile(stateFile)) return;
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(stateFile)) {
            properties.load(in);
            code = properties.getProperty("code");
            ownerToken = properties.getProperty("ownerToken");
            expiresAt = Long.parseLong(properties.getProperty("expiresAt", "0"));
            if (expiresAt > 0 && expiresAt <= System.currentTimeMillis()) {
                code = null;
                ownerToken = null;
                expiresAt = 0L;
            }
        } catch (Exception error) {
            plugin.getLogger().warning("Could not read saved short invite credentials: " + error.getMessage());
            code = null;
            ownerToken = null;
            expiresAt = 0L;
        }
    }

    private void saveState() throws Exception {
        Files.createDirectories(stateFile.getParent());
        Properties properties = new Properties();
        if (code != null) properties.setProperty("code", code);
        if (ownerToken != null) properties.setProperty("ownerToken", ownerToken);
        properties.setProperty("expiresAt", Long.toString(expiresAt));
        try (OutputStream out = Files.newOutputStream(stateFile)) {
            properties.store(out, "e4paper saved short invite credentials; keep this file private");
        }
        try {
            Files.setPosixFilePermissions(stateFile, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | java.io.IOException ignored) {
            // Windows filesystems do not expose POSIX permissions.
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String string(JsonObject json, String key) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : null;
    }

    private static long number(JsonObject json, String key, long fallback) {
        try { return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsLong() : fallback; }
        catch (RuntimeException ignored) { return fallback; }
    }

    public String code() { return code; }

    public void shutdown() {
        BukkitTask task = heartbeatTask;
        heartbeatTask = null;
        if (task != null) task.cancel();
    }

    private static final class HttpFailure extends Exception {
        final int status;
        HttpFailure(int status, String message) { super(message); this.status = status; }
    }
}
