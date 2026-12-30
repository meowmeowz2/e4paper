package link.e4paperlogin;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Properties;
import java.util.UUID;

final class AccountStore {
    private static final int ITERATIONS = 310_000;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path file;
    private final Properties accounts = new Properties();

    AccountStore(Path folder) throws IOException {
        Files.createDirectories(folder);
        file = folder.resolve("accounts.properties");
        if (Files.exists(file)) {
            try (var in = Files.newInputStream(file)) {
                accounts.load(in);
            }
        }
    }

    synchronized boolean exists(UUID uuid) {
        return accounts.containsKey(uuid.toString() + ".hash");
    }

    synchronized void register(UUID uuid, char[] password) throws Exception {
        if (exists(uuid)) throw new IllegalStateException("Account already exists");
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(password, salt, ITERATIONS);
        String key = uuid.toString();
        accounts.setProperty(key + ".salt", Base64.getEncoder().encodeToString(salt));
        accounts.setProperty(key + ".hash", Base64.getEncoder().encodeToString(hash));
        accounts.setProperty(key + ".iterations", Integer.toString(ITERATIONS));
        save();
    }

    synchronized boolean verify(UUID uuid, char[] password) {
        String key = uuid.toString();
        try {
            String saltValue = accounts.getProperty(key + ".salt");
            String hashValue = accounts.getProperty(key + ".hash");
            if (saltValue == null || hashValue == null) return false;
            int iterations = Integer.parseInt(accounts.getProperty(key + ".iterations", "0"));
            if (iterations < 100_000 || iterations > 2_000_000) return false;
            byte[] expected = Base64.getDecoder().decode(hashValue);
            byte[] actual = derive(password, Base64.getDecoder().decode(saltValue), iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception ignored) {
            return false;
        }
    }

    synchronized void changePassword(UUID uuid, char[] password) throws Exception {
        if (!exists(uuid)) throw new IllegalStateException("Account does not exist");
        String key = uuid.toString();
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        accounts.setProperty(key + ".salt", Base64.getEncoder().encodeToString(salt));
        accounts.setProperty(key + ".hash",
                Base64.getEncoder().encodeToString(derive(password, salt, ITERATIONS)));
        accounts.setProperty(key + ".iterations", Integer.toString(ITERATIONS));
        save();
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private void save() throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(temp)) {
            accounts.store(out, "E4PaperLogin password hashes; do not edit while the server is running.");
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
