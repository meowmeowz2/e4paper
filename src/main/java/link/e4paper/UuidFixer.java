package link.e4paper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Async Mojang UUID resolution with a small persistent TTL cache. */
public final class UuidFixer {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type CACHE_TYPE = new TypeToken<Map<String, CacheEntry>>() {}.getType();
    private static final long TTL_MS = Duration.ofHours(24).toMillis();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Path cacheFile;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public UuidFixer(Path dataFolder) {
        cacheFile = dataFolder.resolve("uuid-cache.json");
        load();
    }

    public static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    public CompletableFuture<UUID> resolve(String username) {
        if (username == null || !username.matches("[A-Za-z0-9_]{1,16}")) {
            return CompletableFuture.completedFuture(offlineUuid(username == null ? "" : username));
        }
        String key = username.toLowerCase(java.util.Locale.ROOT);
        CacheEntry found = cache.get(key);
        if (found != null && found.expiresAt > System.currentTimeMillis()) {
            return CompletableFuture.completedFuture(UUID.fromString(found.uuid));
        }
        String encoded = URLEncoder.encode(username, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                "https://api.mojang.com/users/profiles/minecraft/" + encoded))
                .timeout(Duration.ofSeconds(3)).GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() != 200) return offlineUuid(username);
                    try {
                        MojangProfile profile = GSON.fromJson(response.body(), MojangProfile.class);
                        UUID uuid = parse(profile.id);
                        if (uuid == null) return offlineUuid(username);
                        cache.put(key, new CacheEntry(uuid.toString(), System.currentTimeMillis() + TTL_MS));
                        save();
                        return uuid;
                    } catch (RuntimeException ex) {
                        return offlineUuid(username);
                    }
                }).exceptionally(error -> offlineUuid(username));
    }

    private static UUID parse(String raw) {
        if (raw == null) return null;
        String value = raw.replace("-", "");
        if (!value.matches("[0-9a-fA-F]{32}")) return null;
        return UUID.fromString(value.substring(0, 8) + "-" + value.substring(8, 12) + "-"
                + value.substring(12, 16) + "-" + value.substring(16, 20) + "-" + value.substring(20));
    }

    private void load() {
        if (!Files.isRegularFile(cacheFile)) return;
        try {
            Map<String, CacheEntry> stored = GSON.fromJson(Files.readString(cacheFile), CACHE_TYPE);
            if (stored != null) stored.forEach((key, value) -> {
                if (value != null && value.expiresAt > System.currentTimeMillis()) cache.put(key, value);
            });
        } catch (Exception ignored) {}
    }

    private synchronized void save() {
        try {
            Files.createDirectories(cacheFile.getParent());
            Files.writeString(cacheFile, GSON.toJson(cache));
        } catch (IOException ignored) {}
    }

    private static final class MojangProfile { String id; }
    private static final class CacheEntry {
        String uuid;
        long expiresAt;
        CacheEntry(String uuid, long expiresAt) { this.uuid = uuid; this.expiresAt = expiresAt; }
    }
}
