package link.e4paperclient;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class E4PaperClient implements ClientModInitializer {
    public static final String MOD_ID = "e4paperclient";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("e4paperclient initialized; using the shared e4all signaling and invite services.");
        LOGGER.info("Invite service: {}", ClientConfig.INVITE_SERVICE_URL);
        LOGGER.info("Signaling service: {}", ClientConfig.SIGNALING_SERVICE_URL);
        LOGGER.info("Game ALPN: {}", ClientConfig.GAME_ALPN);
    }
}
