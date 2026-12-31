package link.e4paperclient;

import link.e4mc.iroh.Connection;
import link.e4mc.iroh.Endpoint;
import link.e4mc.iroh.Stream;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Direct-only Iroh transport using the same native release and game ALPN as e4all/e4paper.
 * This exposes the QUIC stream; Minecraft's Netty channel bridge is a separate layer.
 */
public final class IrohTransport implements AutoCloseable {
    public static final class StreamHandle implements AutoCloseable {
        private final Connection connection;
        private final Stream stream;

        private StreamHandle(Connection connection, Stream stream) {
            this.connection = connection;
            this.stream = stream;
        }

        public Connection connection() { return connection; }
        public Stream stream() { return stream; }

        @Override
        public void close() {
            try { stream.close(); } catch (Throwable ignored) {}
            try { connection.close(); } catch (Throwable ignored) {}
        }
    }

    private final Endpoint endpoint;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread dispatcher;

    public IrohTransport() throws Exception {
        loadNativeLibrary();
        this.endpoint = new Endpoint(new byte[][] {
                ClientConfig.GAME_ALPN.getBytes(StandardCharsets.UTF_8)
        });
        this.dispatcher = new Thread(this::dispatchCallbacks, "e4paperclient-iroh-dispatch");
        this.dispatcher.setDaemon(true);
        this.dispatcher.start();
    }

    public int localPort() {
        return endpoint.localPort();
    }

    public CompletableFuture<StreamHandle> connect(String rawTicket, List<DirectCandidate> hostCandidates) {
        if (closed.get()) return CompletableFuture.failedFuture(new IllegalStateException("Iroh transport is closed"));
        if (rawTicket == null || rawTicket.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Iroh ticket is empty"));
        }
        List<String> addresses = new ArrayList<>();
        if (hostCandidates != null) {
            for (DirectCandidate candidate : hostCandidates) {
                if (candidate == null || candidate.host() == null || candidate.host().isBlank()) continue;
                String host = candidate.host().contains(":") && !candidate.host().startsWith("[")
                        ? "[" + candidate.host() + "]" : candidate.host();
                addresses.add(host + ":" + candidate.port());
            }
        }
        String[] candidates = addresses.toArray(String[]::new);
        return endpoint.connectWithCandidates(rawTicket, candidates,
                        ClientConfig.GAME_ALPN.getBytes(StandardCharsets.UTF_8))
                .thenCompose(connection -> connection.openBi()
                        .thenApply(stream -> new StreamHandle(connection, stream))
                        .whenComplete((handle, error) -> {
                            if (error != null) {
                                try { connection.close(); } catch (Throwable ignored) {}
                            }
                        }));
    }

    private void dispatchCallbacks() {
        while (!closed.get()) {
            try {
                Runnable callback = endpoint.pollCallbackLoop();
                if (callback != null) callback.run();
                else Thread.sleep(1L);
            } catch (InterruptedException interrupted) {
                if (closed.get()) return;
            } catch (Throwable error) {
                if (!closed.get()) E4PaperClient.LOGGER.warn("Iroh callback loop reported an error", error);
            }
        }
    }

    private static synchronized void loadNativeLibrary() throws Exception {
        String configured = System.getProperty("link.e4paper.p2p.native_path");
        if (configured != null && !configured.isBlank() && Files.isRegularFile(Path.of(configured))) {
            Class.forName("link.e4mc.iroh.Native", true, IrohTransport.class.getClassLoader());
            return;
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String platform;
        String extension;
        if (os.contains("win")) {
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "windows-aarch64" : "windows-x64";
            extension = "dll";
        } else if (os.contains("mac") || os.contains("darwin")) {
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "macos-aarch64" : "macos-x64";
            extension = "dylib";
        } else if (os.contains("linux")) {
            platform = arch.contains("aarch64") || arch.contains("arm64") ? "linux-aarch64" : "linux-x64";
            extension = "so";
        } else {
            throw new IOException("Unsupported Iroh platform: " + os + " / " + arch);
        }

        String resource = "/assets/e4paperclient/natives/" + platform + "." + extension;
        Path directory = FabricLoader.getInstance().getGameDir().resolve("e4paperclient").resolve("natives");
        Files.createDirectories(directory);
        Path library = directory.resolve("e4all-native-5-" + platform + "." + extension);
        try (InputStream input = IrohTransport.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("Iroh native is not bundled for " + platform);
            Path temporary = Files.createTempFile(directory, "iroh-", ".part");
            try {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
                try {
                    Files.move(temporary, library, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException ignored) {
                    Files.move(temporary, library, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        System.setProperty("link.e4paper.p2p.native_path", library.toAbsolutePath().toString());
        Class.forName("link.e4mc.iroh.Native", true, IrohTransport.class.getClassLoader());
        E4PaperClient.LOGGER.info("Loaded shared e4all Iroh native for {}", platform);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        dispatcher.interrupt();
        try { endpoint.close(); } catch (Throwable ignored) {}
    }
}
