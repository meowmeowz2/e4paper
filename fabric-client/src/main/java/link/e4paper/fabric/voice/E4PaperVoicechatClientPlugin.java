package link.e4paper.fabric.voice;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class E4PaperVoicechatClientPlugin implements VoicechatPlugin {
    private static volatile RelayClientVoicechatSocket activeSocket;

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
            // Paper advertises this plugin channel only when e4paper is installed.
            // Otherwise leave SVC's normal UDP socket untouched.
            if (ClientPlayNetworking.canSend(VoicePayload.TYPE.id())) {
                RelayClientVoicechatSocket socket = new RelayClientVoicechatSocket();
                activeSocket = socket;
                event.setSocketImplementation(socket);
            }
        });
    }

    static void deliver(byte[] data) {
        RelayClientVoicechatSocket socket = activeSocket;
        if (socket != null) socket.receive(data);
    }

    static void clear(RelayClientVoicechatSocket socket) {
        if (activeSocket == socket) activeSocket = null;
    }
}
