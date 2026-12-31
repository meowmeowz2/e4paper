package link.e4paperclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class InviteCodeClient {
    public record ResolvedInvite(String code, String ticket, String sessionId, boolean active,
                                 String motd, String protocolVersion, boolean passwordRequired) {}

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final String baseUrl;

    public InviteCodeClient() {
        this(ClientConfig.INVITE_SERVICE_URL);
    }

    public InviteCodeClient(String baseUrl) {
        this.baseUrl = trimSlash(baseUrl);
    }

    public ResolvedInvite resolve(String rawCode) throws Exception {
        String code = ConnectionCode.normalizeShortCode(rawCode);
        if (code == null) throw new IllegalArgumentException("Expected an invite code in XXXX-XXXX format.");
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(baseUrl + "/api/v1/codes/" + code))
                .timeout(Duration.ofSeconds(6))
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404 || response.statusCode() == 410) {
            throw new IllegalStateException("Invite code was not found or has expired.");
        }
        if (response.statusCode() == 429) {
            throw new IllegalStateException("The shared e4all invite service rate-limited this lookup.");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Invite service returned HTTP " + response.statusCode() + ".");
        }
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        String ticket = string(json, "invite");
        JsonObject metadata = json.has("metadata") && json.get("metadata").isJsonObject()
                ? json.getAsJsonObject("metadata") : new JsonObject();
        boolean active = !json.has("active") || json.get("active").getAsBoolean();
        if (!active || ticket == null || ticket.isBlank()) {
            throw new IllegalStateException("The server is currently offline.");
        }
        return new ResolvedInvite(code, ticket, string(json, "sessionId"), true, string(metadata, "motd"),
                string(metadata, "protocolVersion"),
                metadata.has("passwordRequired") && metadata.get("passwordRequired").getAsBoolean());
    }

    private static String string(JsonObject json, String key) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : "";
    }

    private static String trimSlash(String value) {
        return value == null ? "" : value.trim().replaceAll("/+$", "");
    }
}
