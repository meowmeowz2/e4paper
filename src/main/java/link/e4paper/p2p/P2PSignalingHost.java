package link.e4paper.p2p;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import link.e4mc.iroh.Endpoint;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

final class P2PSignalingHost implements AutoCloseable {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int PUNCH_DURATION_MS = 28_000;
    private static final int PUNCH_INTERVAL_MS = 60;

    private final Endpoint endpoint;
    private final String baseUrl;
    private final String sessionId;
    private final String peerId;
    private final List<DirectCandidate> hostCandidates;
    private final Logger logger;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger sequence = new AtomicInteger();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "e4paper-p2p-signaling");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, Set<String>> guestAddresses = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile WebSocket socket;
    private volatile ScheduledFuture<?> reconnectTask;
    private volatile ScheduledFuture<?> pingTask;
    private volatile int reconnectAttempts;
    private volatile boolean welcomed;

    P2PSignalingHost(Endpoint endpoint, String baseUrl, String sessionId,
                     List<DirectCandidate> candidates, Logger logger) {
        this.endpoint = endpoint;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.sessionId = sessionId;
        this.hostCandidates = List.copyOf(candidates);
        this.logger = logger;
        byte[] id = new byte[9];
        RANDOM.nextBytes(id);
        this.peerId = "p_" + Base64.getUrlEncoder().withoutPadding().encodeToString(id);
    }

    void start() {
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            logger.warning("P2P signaling disabled: signaling-service-url must use http:// or https://.");
            return;
        }
        connect();
    }

    private URI websocketUri() {
        String wsBase = baseUrl.startsWith("https://")
                ? "wss://" + baseUrl.substring(8)
                : "ws://" + baseUrl.substring(7);
        return URI.create(wsBase + "/api/v1/sessions/" + sessionId + "/ws?role=host&peerId=" + peerId);
    }

    private void connect() {
        if (closed.get()) return;
        try {
            CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                    .buildAsync(websocketUri(), new Listener())
                    .whenComplete((ws, error) -> {
                        if (error != null) disconnected(null, error);
                    });
        } catch (Throwable error) {
            disconnected(null, error);
        }
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();

        @Override public void onOpen(WebSocket ws) {
            if (closed.get()) {
                ws.abort();
                return;
            }
            socket = ws;
            welcomed = false;
            ws.request(1);
            // The worker sends a welcome frame first. Do not assume that any
            // WebSocket endpoint at this URL speaks the current e4all protocol.
            scheduler.schedule(() -> {
                if (socket == ws && !welcomed) {
                    logger.warning("e4all signaling worker did not send a compatible welcome frame.");
                    ws.abort();
                    disconnected(ws, new IllegalStateException("incompatible signaling worker"));
                }
            }, 5, TimeUnit.SECONDS);
        }

        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                String message = text.toString();
                text.setLength(0);
                try {
                    handleMessage(ws, JsonParser.parseString(message).getAsJsonObject());
                } catch (Throwable error) {
                    logger.fine("Ignoring malformed signaling message: " + error.getMessage());
                }
            }
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onPing(WebSocket ws, ByteBuffer message) {
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            disconnected(ws, new IllegalStateException("WebSocket closed: " + status));
            return null;
        }

        @Override public void onError(WebSocket ws, Throwable error) {
            disconnected(ws, error);
        }
    }

    private void sendCandidates() {
        JsonArray array = new JsonArray();
        for (DirectCandidate candidate : hostCandidates) {
            JsonObject item = new JsonObject();
            item.addProperty("type", candidate.type().name());
            item.addProperty("host", candidate.host());
            item.addProperty("port", candidate.port());
            item.addProperty("ts", candidate.createdAtMs());
            array.add(item);
        }
        if (array.isEmpty()) return;
        JsonObject frame = new JsonObject();
        frame.addProperty("type", "candidates");
        frame.addProperty("seq", sequence.incrementAndGet());
        frame.add("candidates", array);
        send(frame);
    }

    private void handleMessage(WebSocket source, JsonObject message) {
        if (socket != source || closed.get()) return;
        String type = string(message, "type");
        if ("welcome".equals(type)) {
            JsonArray capabilities = message.has("capabilities") && message.get("capabilities").isJsonArray()
                    ? message.getAsJsonArray("capabilities") : new JsonArray();
            boolean protocolPing = false;
            for (JsonElement capability : capabilities) {
                if ("protocol_ping".equals(capability.getAsString())) protocolPing = true;
            }
            if (!protocolPing || (message.has("relaysGameData") && message.get("relaysGameData").getAsBoolean())) {
                logger.warning("Incompatible e4all signaling worker; expected direct-only protocol capabilities.");
                source.abort();
                disconnected(source, new IllegalStateException("incompatible signaling worker"));
                return;
            }
            welcomed = true;
            reconnectAttempts = 0;
            JsonArray candidates = message.has("candidates") && message.get("candidates").isJsonArray()
                    ? message.getAsJsonArray("candidates") : new JsonArray();
            mergeGuestCandidates(candidates, "");
            sendCandidates();
            schedulePing();
            logger.info("Connected to compatible e4all signaling worker (metadata only; game traffic remains direct).");
        } else if ("candidates".equals(type)) {
            JsonArray candidates = message.has("candidates") && message.get("candidates").isJsonArray()
                    ? message.getAsJsonArray("candidates") : new JsonArray();
            mergeGuestCandidates(candidates, string(message, "peerId"));
        } else if ("error".equals(type)) {
            String error = string(message, "error");
            if ("unsupported_message_type".equals(error) || "missing_session_metadata".equals(error)) {
                logger.warning("e4all signaling worker rejected the current protocol; disabling this signaling connection.");
                source.abort();
                close();
                return;
            }
        } else if ("punch_at".equals(type)) {
            String role = string(message, "fromRole");
            if (!role.isEmpty() && !"guest".equals(role)) return;
            String peer = string(message, "peerId");
            Set<String> exact = guestAddresses.get(peer);
            Set<String> fallback = guestAddresses.get("");
            Set<String> addresses = new LinkedHashSet<>();
            if (exact != null) addresses.addAll(exact);
            if (fallback != null) addresses.addAll(fallback);
            if (addresses.isEmpty()) guestAddresses.values().forEach(addresses::addAll);
            if (!addresses.isEmpty() && endpoint.supportsHolePunch()) {
                long punchAt = number(message, "punchAtMs", System.currentTimeMillis());
                long serverNow = number(message, "serverNowMs", 0L);
                long now = System.currentTimeMillis();
                long delay = serverNow > 0 ? Math.max(0, Math.min(2000, punchAt - serverNow))
                        : Math.max(0, Math.min(2000, punchAt - now));
                String[] peers = addresses.toArray(new String[0]);
                logger.info("Starting direct UDP hole punching toward " + peers.length
                        + " guest candidate(s) for peer " + (peer.isEmpty() ? "(unknown)" : peer)
                        + " (delay=" + delay + "ms).");
                endpoint.punchPeers(peers, now + delay, PUNCH_DURATION_MS, PUNCH_INTERVAL_MS)
                        .whenComplete((count, error) -> {
                            if (error != null) {
                                logger.warning("Iroh UDP hole-punch operation failed: " + describe(error));
                            } else {
                                logger.info("Iroh UDP hole-punch operation completed (result=" + count
                                        + ", candidates=" + peers.length + ").");
                            }
                        });
            }
        }
    }

    private void mergeGuestCandidates(JsonArray candidates, String framePeerId) {
        for (JsonElement element : candidates) {
            try {
                JsonObject item = element.getAsJsonObject();
                String type = string(item, "type");
                if (!Set.of("LAN", "IPV6_GLOBAL", "IPV4_PUBLIC", "IPV4_PCP",
                        "IPV4_NAT_PMP", "IPV4_UPNP", "IPV4_STUN").contains(type)) continue;
                String host = string(item, "host");
                int port = (int) number(item, "port", 0);
                if (host.isBlank() || port < 1 || port > 65535) continue;
                String peer = string(item, "peerId");
                if (peer.isEmpty()) peer = string(item, "peer_id");
                if (peer.isEmpty()) peer = framePeerId == null ? "" : framePeerId;
                String address = host.contains(":") ? "[" + host + "]:" + port : host + ":" + port;
                guestAddresses.computeIfAbsent(peer, ignored -> java.util.concurrent.ConcurrentHashMap.newKeySet())
                        .add(address);
            } catch (Throwable ignored) {
            }
        }
    }

    private void schedulePing() {
        ScheduledFuture<?> old = pingTask;
        if (old != null) old.cancel(false);
        pingTask = scheduler.scheduleAtFixedRate(() -> {
            JsonObject ping = new JsonObject();
            ping.addProperty("type", "ping");
            ping.addProperty("seq", sequence.incrementAndGet());
            send(ping);
        }, 20, 20, TimeUnit.SECONDS);
    }

    private void send(JsonObject frame) {
        WebSocket ws = socket;
        if (ws == null || closed.get() || !welcomed) return;
        ws.sendText(frame.toString(), true).whenComplete((ignored, error) -> {
            if (error != null) disconnected(ws, error);
        });
    }

    private void disconnected(WebSocket expected, Throwable error) {
        if (closed.get()) return;
        if (expected != null && socket != expected) return;
        socket = null;
        welcomed = false;
        ScheduledFuture<?> ping = pingTask;
        pingTask = null;
        if (ping != null) ping.cancel(false);
        if (reconnectTask != null && !reconnectTask.isDone()) return;
        if (reconnectAttempts >= 8) {
            logger.warning("P2P signaling stopped reconnecting after 8 failures; direct ticket connections remain available.");
            return;
        }
        long delay = Math.min(30_000L, 500L << Math.min(6, reconnectAttempts++));
        logger.warning("P2P signaling disconnected (" + (error == null ? "unknown error" : error.getMessage())
                + "); retrying in " + delay + "ms.");
        reconnectTask = scheduler.schedule(this::connect, delay, TimeUnit.MILLISECONDS);
    }

    private static String string(JsonObject object, String key) {
        try { return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : ""; }
        catch (Throwable ignored) { return ""; }
    }

    private static String describe(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        String message = current.getMessage();
        return current.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static long number(JsonObject object, String key, long fallback) {
        try { return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsLong() : fallback; }
        catch (Throwable ignored) { return fallback; }
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        ScheduledFuture<?> reconnect = reconnectTask;
        if (reconnect != null) reconnect.cancel(false);
        ScheduledFuture<?> ping = pingTask;
        if (ping != null) ping.cancel(false);
        WebSocket ws = socket;
        socket = null;
        if (ws != null) {
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "host stopped"); }
            catch (Throwable ignored) { ws.abort(); }
        }
        scheduler.shutdownNow();
    }
}
