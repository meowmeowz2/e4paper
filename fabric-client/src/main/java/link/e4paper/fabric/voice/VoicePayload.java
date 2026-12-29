package link.e4paper.fabric.voice;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record VoicePayload(byte[] data) implements CustomPacketPayload {
    public static final Type<VoicePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("e4paper", "voice"));

    public static final StreamCodec<RegistryFriendlyByteBuf, VoicePayload> CODEC =
            StreamCodec.of(
                    (buf, payload) -> buf.writeByteArray(payload.data),
                    buf -> new VoicePayload(buf.readByteArray(8192))
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
