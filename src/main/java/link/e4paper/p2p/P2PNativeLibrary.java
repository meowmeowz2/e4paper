package link.e4paper.p2p;

import link.e4paper.E4PaperPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

final class P2PNativeLibrary {
    private P2PNativeLibrary() {}

    static synchronized void load(E4PaperPlugin plugin) throws IOException {
        if (System.getProperty("link.e4paper.p2p.native_path") != null) return;

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String platform;
        String extension;
        if (os.contains("win")) {
            extension = "dll";
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "windows-aarch64" : "windows-x64";
        } else if (os.contains("mac") || os.contains("darwin")) {
            extension = "dylib";
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "macos-aarch64" : "macos-x64";
        } else if (os.contains("linux")) {
            extension = "so";
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "linux-aarch64" : "linux-x64";
        } else {
            throw new IOException("Unsupported e4all P2P host platform: " + os + " / " + arch);
        }

        String resource = "/assets/e4paper/natives/" + platform + "." + extension;
        Path directory = plugin.getDataFolder().toPath().resolve("p2p-native");
        Files.createDirectories(directory);
        Path library = directory.resolve("e4all-native-5-" + platform + "." + extension);
        try (InputStream in = P2PNativeLibrary.class.getResourceAsStream(resource)) {
            if (in == null) throw new IOException("P2P native library is not bundled for " + platform);
            Path temp = Files.createTempFile(directory, "native-", ".part");
            try {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(temp, library, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException ignored) {
                    Files.move(temp, library, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        library.toFile().setReadable(true, true);
        library.toFile().setExecutable(true, true);
        System.setProperty("link.e4paper.p2p.native_path", library.toAbsolutePath().toString());
        try {
            Class.forName("link.e4mc.iroh.Native", true, plugin.getClass().getClassLoader());
        } catch (ClassNotFoundException error) {
            throw new IOException("e4all Iroh JNI wrapper is missing", error);
        }
        plugin.getLogger().info("Loaded e4all Iroh native library for " + platform + ".");
    }
}
