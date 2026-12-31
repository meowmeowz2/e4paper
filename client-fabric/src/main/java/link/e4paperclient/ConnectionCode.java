package link.e4paperclient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class ConnectionCode {
    public enum Kind { LONG_DIRECT, SHORT_INVITE, INVALID }

    public record Parsed(Kind kind, String raw, String ticket, String shortCode,
                         long createdAtMs, String sessionId, List<DirectCandidate> candidates,
                         String error) {
        public boolean valid() { return kind != Kind.INVALID && error == null; }
    }

    private ConnectionCode() {}

    public static Parsed parse(String input) {
        if (input == null || input.isBlank()) return invalid(input, "Enter an invite code.");
        String value = input.trim();
        if (value.toLowerCase(Locale.ROOT).endsWith(".e4all")) {
            value = value.substring(0, value.length() - 6);
        }
        if (value.startsWith("v1_")) return parseLong(input, value.substring(3));
        String normalized = normalizeShortCode(value);
        if (normalized != null) {
            return new Parsed(Kind.SHORT_INVITE, input, null, normalized, 0L, null, List.of(), null);
        }
        return invalid(input, "That does not look like an e4all/e4paper invite code.");
    }

    public static String normalizeShortCode(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replace("-", "").replaceAll("\\s", "")
                .toUpperCase(Locale.ROOT).replace('O', '0')
                .replace('I', '1').replace('L', '1');
        if (!cleaned.matches("[0-9A-TV-Z]{8}")) return null;
        return cleaned.substring(0, 4) + "-" + cleaned.substring(4);
    }

    private static Parsed parseLong(String raw, String body) {
        if (body.isBlank()) return invalid(raw, "That long code is incomplete.");
        String ticket = body;
        String metadata = null;
        int hash = body.indexOf('#');
        if (hash >= 0) {
            ticket = body.substring(0, hash).trim();
            metadata = body.substring(hash + 1).trim();
        }
        if (ticket.isBlank()) return invalid(raw, "That long code is incomplete.");

        long createdAt = 0L;
        String sessionId = null;
        List<DirectCandidate> candidates = new ArrayList<>();
        if (metadata != null && !metadata.isBlank()) {
            try {
                String decoded = new String(Base64.getUrlDecoder().decode(metadata), StandardCharsets.UTF_8);
                for (String item : decoded.split(";")) {
                    if (item.startsWith("t=")) createdAt = Long.parseLong(item.substring(2));
                    else if (item.startsWith("s=")) sessionId = sanitizeSessionId(item.substring(2));
                    else if (item.startsWith("c=")) {
                        String[] fields = item.substring(2).split("\\|", 3);
                        if (fields.length == 3) {
                            DirectCandidate.Type type = DirectCandidate.Type.valueOf(fields[0]);
                            if (type != DirectCandidate.Type.IROH_TICKET) {
                                candidates.add(DirectCandidate.address(type, fields[1],
                                        Integer.parseInt(fields[2]), createdAt));
                            }
                        }
                    }
                }
            } catch (RuntimeException error) {
                return invalid(raw, "That long code contains invalid metadata.");
            }
        }
        candidates.sort(Comparator.comparingInt((DirectCandidate c) -> c.type().priority()).reversed());
        return new Parsed(Kind.LONG_DIRECT, raw, ticket, null, createdAt, sessionId,
                List.copyOf(candidates), null);
    }

    private static String sanitizeSessionId(String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{1,128}")) return null;
        return raw;
    }

    private static Parsed invalid(String raw, String error) {
        return new Parsed(Kind.INVALID, raw == null ? "" : raw, null, null,
                0L, null, List.of(), error);
    }
}
