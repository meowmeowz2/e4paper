package link.e4paper.fabric.voice;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class E4PaperVoicechatClientPlugin implements VoicechatPlugin {
    private static volatile RelayClientVoicechatSocket activeSocket;
    private static volatile boolean relayServer;

    @Override
    public String getPluginId() {
        return "e4paper_svc";
    }

    @Override
    public void initialize(VoicechatApi api) {
        PayloadRegistration.register();
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(ClientVoicechatInitializationEvent.class, event -> {
            // Do not replace SVC's normal UDP socket on direct connections.
            // The server sends this marker only to connections forwarded by
            // e4paper's local QUIC-to-TCP bridge.
            if (relayServer && ClientPlayNetworking.canSend(VoicePayload.TYPE.id())) {
                RelayClientVoicechatSocket socket = new RelayClientVoicechatSocket();
                activeSocket = socket;
                event.setSocketImplementation(socket);
            }
        });
    }

    static void markRelayServer() {
        relayServer = true;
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
