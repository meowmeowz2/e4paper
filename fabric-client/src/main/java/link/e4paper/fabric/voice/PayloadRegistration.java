package link.e4paper.fabric.voice;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PayloadRegistration {
    private static final Logger LOGGER = LoggerFactory.getLogger("e4paper-svc");
    private static boolean registered;

    private PayloadRegistration() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        PayloadTypeRegistry.playC2S().register(VoicePayload.TYPE, VoicePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(VoicePayload.TYPE, VoicePayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(VoicePayload.TYPE, (payload, context) -> {
            byte[] data = payload.data();
            context.client().execute(() -> {
                if (data.length == 1 && data[0] == 3) {
                    E4PaperVoicechatClientPlugin.markRelayServer();
                } else if (data.length > 1 && data[0] == 2) {
                    E4PaperVoicechatClientPlugin.deliver(java.util.Arrays.copyOfRange(data, 1, data.length));
                }
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> E4PaperVoicechatClientPlugin.resetRelayServer());
        LOGGER.info("Registered e4paper SVC plugin-message payload receiver.");
    }
}