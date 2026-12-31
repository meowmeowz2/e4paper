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
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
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
        private final IrohTransport owner;
        private final Connection connection;
        private final Stream stream;

        private StreamHandle(IrohTransport owner, Connection connection, Stream stream) {
            this.owner = owner;
            this.connection = connection;
            this.stream = stream;
        }

        public Connection connection() { return connection; }
        public Stream stream() { return stream; }

        @Override
        public void close() {
            try { stream.close(); } catch (Throwable ignored) {}
            try { connection.close(); } catch (Throwable ignored) {}
            owner.close();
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

    /** Collect LAN and STUN-reflexive candidates in the format accepted by e4all. */
    public List<DirectCandidate> discoverCandidates() {
        int port = localPort();
        if (port < 1 || port > 65535) return List.of();
        List<DirectCandidate> candidates = new ArrayList<>();
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                try {
                    if (!network.isUp() || network.isLoopback() || network.isVirtual()) continue;
                } catch (Exception ignored) { continue; }
                var addresses = network.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                            || address.isMulticastAddress() || address.isAnyLocalAddress()) continue;
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        candidates.add(DirectCandidate.address(DirectCandidate.Type.LAN,
                                address.getHostAddress(), port, System.currentTimeMillis()));
                    } else if (address instanceof Inet6Address) {
                        if (address.isSiteLocalAddress()) {
                            candidates.add(DirectCandidate.address(DirectCandidate.Type.LAN,
                                    address.getHostAddress().split("%")[0], port, System.currentTimeMillis()));
                        } else {
                            candidates.add(DirectCandidate.address(DirectCandidate.Type.IPV6_GLOBAL,
                                    address.getHostAddress().split("%")[0], port, System.currentTimeMillis()));
                        }
                    } else if (address instanceof Inet4Address) {
                        candidates.add(DirectCandidate.address(DirectCandidate.Type.IPV4_PUBLIC,
                                address.getHostAddress(), port, System.currentTimeMillis()));
                    }
                }
            }
        } catch (Exception error) {
            E4PaperClient.LOGGER.debug("Could not enumerate local network interfaces", error);
        }

        try {
            String reflexive = endpoint.discoverReflexive(ClientConfig.STUN_SERVERS, 2500)
                    .get(3, java.util.concurrent.TimeUnit.SECONDS);
            DirectCandidate candidate = parseReflexive(reflexive);
            if (candidate != null) candidates.add(candidate);
        } catch (Exception error) {
            E4PaperClient.LOGGER.debug("STUN discovery did not return a candidate", error);
        }
        return List.copyOf(candidates);
    }

    public CompletableFuture<Integer> punchPeers(List<DirectCandidate> candidates, long punchAtEpochMs) {
        List<String> addresses = new ArrayList<>();
        if (candidates != null) {
            for (DirectCandidate candidate : candidates) {
                if (candidate == null || candidate.host() == null || candidate.port() < 1) continue;
                String host = candidate.host().contains(":") && !candidate.host().startsWith("[")
                        ? "[" + candidate.host() + "]" : candidate.host();
                addresses.add(host + ":" + candidate.port());
            }
        }
        return endpoint.punchPeers(addresses.toArray(String[]::new), punchAtEpochMs, 2500, 40);
    }

    private static DirectCandidate parseReflexive(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        String host;
        String portText;
        if (value.startsWith("[")) {
            int end = value.indexOf("]:");
            if (end < 0) return null;
            host = value.substring(1, end);
            portText = value.substring(end + 2);
        } else {
            int colon = value.lastIndexOf(':');
            if (colon <= 0) return null;
            host = value.substring(0, colon);
            portText = value.substring(colon + 1);
        }
        try {
            int port = Integer.parseInt(portText);
            if (port < 1 || port > 65535) return null;
            DirectCandidate.Type type = host.contains(":")
                    ? DirectCandidate.Type.IPV6_GLOBAL : DirectCandidate.Type.IPV4_STUN;
            return DirectCandidate.address(type, host, port, System.currentTimeMillis());
        } catch (NumberFormatException ignored) {
            return null;
        }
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
                        .thenApply(stream -> new StreamHandle(this, connection, stream))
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
