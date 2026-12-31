package link.e4paperclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public final class SignalingClient {
    public record ReadySignal(long punchAtMs, long serverNowMs) {}

    public record Snapshot(List<DirectCandidate> candidates, Long punchAtMs,
                           long serverNowMs, List<JsonObject> signals) {}

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();
    private final String baseUrl;

    public SignalingClient() {
        this(ClientConfig.SIGNALING_SERVICE_URL);
    }

    public SignalingClient(String baseUrl) {
        this.baseUrl = trimSlash(baseUrl);
    }

    public URI webSocketUri(String sessionId, String role, String peerId) {
        if (sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("sessionId is empty");
        if (!"host".equals(role) && !"guest".equals(role)) throw new IllegalArgumentException("role must be host or guest");
        String wsBase = baseUrl.startsWith("https://")
                ? "wss://" + baseUrl.substring(8)
                : "ws://" + baseUrl.substring(7);
        String uri = wsBase + "/api/v1/sessions/" + sessionId + "/ws?role=" + role;
        if (peerId != null && !peerId.isBlank()) {
            uri += "&peerId=" + URLEncoder.encode(peerId.trim(), StandardCharsets.UTF_8);
        }
        return URI.create(uri);
    }

    public java.util.concurrent.CompletableFuture<java.net.http.WebSocket> openWebSocket(
            String sessionId, String role, String peerId,
            java.util.function.Consumer<JsonObject> onMessage) {
        return http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(6))
                .buildAsync(webSocketUri(sessionId, role, peerId), new java.net.http.WebSocket.Listener() {
                    private final StringBuilder fragments = new StringBuilder();

                    @Override
                    public void onOpen(java.net.http.WebSocket webSocket) {
                        webSocket.request(1);
                    }

                    @Override
                    public java.util.concurrent.CompletionStage<?> onText(
                            java.net.http.WebSocket webSocket, CharSequence data, boolean last) {
                        fragments.append(data);
                        if (last) {
                            String frame = fragments.toString();
                            fragments.setLength(0);
                            try {
                                var parsed = JsonParser.parseString(frame);
                                if (parsed.isJsonObject() && onMessage != null) {
                                    onMessage.accept(parsed.getAsJsonObject());
                                }
                            } catch (RuntimeException error) {
                                E4PaperClient.LOGGER.warn("Ignoring malformed e4all signaling frame", error);
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public void onError(java.net.http.WebSocket webSocket, Throwable error) {
                        E4PaperClient.LOGGER.warn("e4all signaling WebSocket failed", error);
                    }
                });
    }

    public static java.util.concurrent.CompletableFuture<Void> sendFrame(
            java.net.http.WebSocket socket, JsonObject frame) {
        return socket.sendText(frame.toString(), true).thenApply(ignored -> null);
    }

    public void publishCandidates(String sessionId, String role, String peerId,
                                  List<DirectCandidate> candidates) throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("role", role);
        if (peerId != null && !peerId.isBlank()) payload.addProperty("peerId", peerId.trim());
        JsonArray array = new JsonArray();
        for (DirectCandidate candidate : candidates) {
            if (candidate.type() == DirectCandidate.Type.IROH_TICKET) continue;
            JsonObject item = new JsonObject();
            item.addProperty("type", candidate.type().name());
            item.addProperty("host", candidate.host());
            item.addProperty("port", candidate.port());
            item.addProperty("ts", candidate.timestamp());
            array.add(item);
        }
        payload.add("candidates", array);
        post("/api/v1/sessions/" + sessionId + "/candidates", payload);
    }

    public long signalReady(String sessionId, String role, String peerId) throws Exception {
        return signalReadyRecord(sessionId, role, peerId).punchAtMs();
    }

    public ReadySignal signalReadyRecord(String sessionId, String role, String peerId) throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("role", role);
        if (peerId != null && !peerId.isBlank()) payload.addProperty("peerId", peerId.trim());
        JsonObject response = post("/api/v1/sessions/" + sessionId + "/ready", payload);
        long punchAt = response.has("punchAtMs")
                ? response.get("punchAtMs").getAsLong() : System.currentTimeMillis();
        long serverNow = response.has("serverNowMs") && !response.get("serverNowMs").isJsonNull()
                ? response.get("serverNowMs").getAsLong() : 0L;
        return new ReadySignal(punchAt, serverNow);
    }

    public Snapshot fetchSnapshot(String sessionId, String role, String peerId) throws Exception {
        String query = "?role=" + role;
        if (peerId != null && !peerId.isBlank()) {
            query += "&peerId=" + URLEncoder.encode(peerId.trim(), StandardCharsets.UTF_8);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl
                        + "/api/v1/sessions/" + sessionId + "/candidates" + query))
                .timeout(Duration.ofSeconds(6)).header("Accept", "application/json").GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        ensureSuccess(response.statusCode(), response.body());
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        List<DirectCandidate> candidates = new ArrayList<>();
        if (json.has("candidates") && json.get("candidates").isJsonArray()) {
            for (var element : json.getAsJsonArray("candidates")) {
                try {
                    JsonObject item = element.getAsJsonObject();
                    candidates.add(new DirectCandidate(
                            DirectCandidate.Type.valueOf(item.get("type").getAsString()),
                            item.get("host").getAsString(), item.get("port").getAsInt(),
                            item.has("ts") ? item.get("ts").getAsLong() : System.currentTimeMillis()));
                } catch (RuntimeException ignored) {}
            }
        }
        List<JsonObject> signals = new ArrayList<>();
        if (json.has("signals") && json.get("signals").isJsonArray()) {
            for (var element : json.getAsJsonArray("signals")) {
                if (element.isJsonObject()) signals.add(element.getAsJsonObject());
            }
        }
        Long punchAt = json.has("punchAtMs") && !json.get("punchAtMs").isJsonNull()
                ? json.get("punchAtMs").getAsLong() : null;
        long serverNow = json.has("serverNowMs") && !json.get("serverNowMs").isJsonNull()
                ? json.get("serverNowMs").getAsLong() : 0L;
        return new Snapshot(List.copyOf(candidates), punchAt, serverNow, List.copyOf(signals));
    }

    private JsonObject post(String path, JsonObject payload) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        ensureSuccess(response.statusCode(), response.body());
        return response.body().isBlank() ? new JsonObject()
                : JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static void ensureSuccess(int status, String body) {
        if (status == 429) throw new IllegalStateException("The shared e4all signaling service rate-limited this request.");
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("e4all signaling returned HTTP " + status + ".");
        }
    }

    private static String trimSlash(String value) {
        return value == null ? "" : value.trim().replaceAll("/+$", "");
    }
}
