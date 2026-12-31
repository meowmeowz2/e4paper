package link.e4paperclient;

/**
 * The public service endpoints intentionally match e4all's defaults.
 * Keep these in sync with link.e4all.Config in the upstream client.
 */
public final class ClientConfig {
    public static final String INVITE_SERVICE_URL =
            "https://e4all-invite-code-worker.e4all.workers.dev";
    public static final String SIGNALING_SERVICE_URL =
            "https://e4all-signaling-v2.e4all.workers.dev";
    public static final String GAME_ALPN = "e4mc-dialtone";
    public static final String VOICE_ALPN = "e4all-voice";
    public static final String[] STUN_SERVERS = {
            "stun:stun.l.google.com:19302",
            "stun:stun.cloudflare.com:3478"
    };

    private ClientConfig() {}
}
