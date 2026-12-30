package link.e4paper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Password accounts keyed by the existing OfflinePlayer UUID. */
public final class PasswordAuth {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type DATA_TYPE = new TypeToken<Map<String, Account>>() {}.getType();
    private static final int ITERATIONS = 210_000;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path file;
    private final Map<String, Account> accounts = new HashMap<>();

    public PasswordAuth(Path dataFolder) {
        file = dataFolder.resolve("password-accounts.json");
        load();
    }

    public static UUID playerKey(String name) {
        return UuidFixer.offlineUuid(name);
    }

    public synchronized boolean hasAccount(UUID uuid) {
        return accounts.containsKey(uuid.toString());
    }

    public synchronized boolean register(UUID uuid, String password) throws Exception {
        String key = uuid.toString();
        if (accounts.containsKey(key)) return false;
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(password, salt, ITERATIONS);
        accounts.put(key, new Account(Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(hash), ITERATIONS));
        save();
        return true;
    }

    public synchronized boolean verify(UUID uuid, String password) {
        Account account = accounts.get(uuid.toString());
        if (account == null) return false;
        try {
            byte[] salt = Base64.getDecoder().decode(account.salt);
            byte[] expected = Base64.getDecoder().decode(account.hash);
            byte[] actual = derive(password, salt, account.iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            Map<String, Account> loaded = GSON.fromJson(Files.readString(file), DATA_TYPE);
            if (loaded != null) accounts.putAll(loaded);
        } catch (Exception error) {
            throw new IllegalStateException("Could not read password account database; refusing to overwrite it.", error);
        }
    }

    private void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, GSON.toJson(accounts));
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final class Account {
        String salt;
        String hash;
        int iterations;
        Account(String salt, String hash, int iterations) {
            this.salt = salt;
            this.hash = hash;
            this.iterations = iterations;
        }
    }
}
