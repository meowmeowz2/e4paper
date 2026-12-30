package link.e4paper.fabric.voice;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class E4PaperVoicechatClientPlugin implements VoicechatPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("e4paper-svc");
    private static volatile RelayClientVoicechatSocket activeSocket;
    private static volatile boolean relayServer;

    @Override public String getPluginId() { return "e4paper_svc"; }
    @Override public void initialize(VoicechatApi api) { PayloadRegistration.register(); }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(ClientVoicechatInitializationEvent.class, event -> {
            boolean channelAvailable = ClientPlayNetworking.canSend(VoicePayload.TYPE.id());
            LOGGER.info("SVC initialization: relayHandshake={}, e4paperChannelAvailable={}", relayServer, channelAvailable);
            if (relayServer && channelAvailable) {
                RelayClientVoicechatSocket socket = new RelayClientVoicechatSocket();
                activeSocket = socket;
                event.setSocketImplementation(socket);
                LOGGER.info("Selected e4paper relay voice socket.");
            } else {
                LOGGER.info("Keeping SVC's normal UDP voice socket.");
            }
        });
    }

    static void markRelayServer() {
        relayServer = true;
        LOGGER.info("Received e4paper relay handshake from server.");
    }

    static void resetRelayServer() {
        relayServer = false;
        RelayClientVoicechatSocket socket = activeSocket;
        activeSocket = null;
        if (socket != null) socket.close();
    }

    static void deliver(byte[] data) {
        RelayClientVoicechatSocket socket = activeSocket;
        if (socket != null) socket.receive(data);
    }

    static void clear(RelayClientVoicechatSocket socket) {
        if (activeSocket == socket) activeSocket = null;
    }
}