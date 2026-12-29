package link.e4paper.voice;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartingEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import link.e4paper.E4PaperPlugin;

public final class E4PaperVoicechatPlugin implements VoicechatPlugin {
    private final E4PaperPlugin plugin;
    private volatile RelayVoicechatSocket socket;

    public E4PaperVoicechatPlugin(E4PaperPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getPluginId() {
        return "e4paper";
    }

    @Override
    public void initialize(VoicechatApi api) {
        plugin.getLogger().info("Simple Voice Chat API connected.");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartingEvent.class, event -> {
            RelayVoicechatSocket current = new RelayVoicechatSocket(plugin);
            socket = current;
            event.setSocketImplementation(current);
            plugin.getLogger().info("Simple Voice Chat traffic will use the e4paper player-message relay.");
        });
        registration.registerEvent(VoicechatServerStoppedEvent.class, event -> {
            RelayVoicechatSocket current = socket;
            socket = null;
            if (current != null) current.close();
        });
    }

    public void registerWithVoicechat() {
        BukkitVoicechatService service = plugin.getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            plugin.getLogger().warning("Simple Voice Chat service was not available. Voice relay integration is disabled.");
            return;
        }
        service.registerPlugin(this);
        plugin.getLogger().info("Registered e4paper Simple Voice Chat integration.");
    }

    public void shutdown() {
        RelayVoicechatSocket current = socket;
        socket = null;
        if (current != null) current.close();
    }
}
