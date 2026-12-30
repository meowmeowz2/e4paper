package link.e4paper.p2p;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Adapts unencrypted Minecraft login traffic for e4all Dialtone.
 *
 * Premium authentication enables Minecraft stream encryption after the
 * client sends Login Encryption Response. From that point onward packet
 * boundaries are opaque, so the bridge must pass bytes through unchanged.
 * For encrypted/Premium connections, the Paper compression threshold must
 * be disabled because Dialtone does not support Minecraft compression.
 */
final class MinecraftCompressionBridge {
    private static final int MAX_FRAME_BYTES = 8 * 1024 * 1024;

    private final FrameDecoder clientFrames = new FrameDecoder();
    private final FrameDecoder serverFrames = new FrameDecoder();
    private volatile int compressionThreshold = -1;
    private volatile boolean loginPhase;
    private volatile boolean encryptionStarted;
    private volatile boolean encryptionPassthrough;

    synchronized byte[] fromClient(byte[] bytes) throws Exception {
        if (encryptionPassthrough || encryptionStarted) return bytes;

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        List<byte[]> packets = clientFrames.accept(bytes, this::shouldStopForEncryptionResponse);
        for (byte[] packet : packets) {
            if (!loginPhase) updateLoginPhase(packet);
            int threshold = compressionThreshold;
            writeFrame(output, threshold < 0 ? packet : encodeCompressedPacket(packet, threshold));

            // The Encryption Response itself is still plaintext. All following
            // bytes on both directions are encrypted and must remain untouched.
            if (isEncryptionResponse(packet)) {
                encryptionStarted = true;
                byte[] encryptedTail = clientFrames.drainPending();
                output.write(encryptedTail);
                break;
            }
        }
        return output.toByteArray();
    }

    synchronized byte[] fromServer(byte[] bytes) throws Exception {
        if (encryptionPassthrough || encryptionStarted) return bytes;

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] packet : serverFrames.accept(bytes, ignored -> false)) {
            VarInt packetIdValue = readVarInt(packet, 0);
            if (packetIdValue == null) throw new IllegalStateException("Empty Minecraft server packet");
            int packetId = packetIdValue.value;
            if (loginPhase && compressionThreshold < 0 && packetId == 3) {
                VarInt threshold = readVarInt(packet, packetIdValue.bytes);
                if (threshold == null || threshold.bytes == 0 || threshold.value < 0) {
                    throw new IllegalStateException("Invalid Minecraft login compression threshold");
                }
                compressionThreshold = threshold.value;
                continue; // e4all suppresses this packet for Dialtone connections.
            }

            int threshold = compressionThreshold;
            byte[] plainPacket = threshold < 0 ? packet : decodeCompressedPacket(packet);
            writeFrame(output, plainPacket);

            // Once Paper sends the Login Encryption Request, the next client
            // packet is the plaintext Encryption Response and the stream becomes
            // encrypted immediately afterwards. With compression disabled (the
            // required e4all Dialtone setting), stop parsing both directions and
            // pass the original byte stream through. This avoids packet-boundary
            // races when the encryption response and encrypted bytes are coalesced.
            if (loginPhase && threshold < 0 && isEncryptionRequest(plainPacket)) {
                encryptionPassthrough = true;
                byte[] trailing = serverFrames.drainPending();
                output.write(trailing);
                break;
            }
        }
        return output.toByteArray();
    }

    private boolean shouldStopForEncryptionResponse(byte[] packet) {
        if (!loginPhase) updateLoginPhase(packet);
        return isEncryptionResponse(packet);
    }

    private boolean isEncryptionRequest(byte[] packet) {
        if (!loginPhase) return false;
        VarInt id = readVarInt(packet, 0);
        // Login clientbound packet 0x01 is Encryption Request.
        return id != null && id.value == 1;
    }

    private boolean isEncryptionResponse(byte[] packet) {
        if (!loginPhase) return false;
        VarInt id = readVarInt(packet, 0);
        // Login serverbound packet 0x01 is Encryption Response.
        return id != null && id.value == 1;
    }

    private void updateLoginPhase(byte[] packet) {
        try {
            VarInt id = readVarInt(packet, 0);
            if (id == null || id.value != 0) return;
            int offset = id.bytes;
            VarInt protocol = readVarInt(packet, offset);
            if (protocol == null) return;
            offset += protocol.bytes;
            VarInt hostLength = readVarInt(packet, offset);
            if (hostLength == null || hostLength.value < 0) return;
            offset += hostLength.bytes + hostLength.value;
            if (offset + 2 > packet.length) return;
            offset += 2; // server port
            VarInt nextState = readVarInt(packet, offset);
            loginPhase = nextState != null && nextState.value == 2;
        } catch (RuntimeException ignored) {
            // Non-handshake packets do not affect the phase.
        }
    }

    private static byte[] encodeCompressedPacket(byte[] packet, int threshold) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (packet.length >= threshold) {
            writeVarInt(body, packet.length);
            Deflater deflater = new Deflater();
            try {
                deflater.setInput(packet);
                deflater.finish();
                byte[] buffer = new byte[8192];
                while (!deflater.finished()) {
                    int count = deflater.deflate(buffer);
                    if (count == 0 && deflater.needsInput()) break;
                    body.write(buffer, 0, count);
                }
            } finally {
                deflater.end();
            }
        } else {
            writeVarInt(body, 0);
            body.write(packet);
        }
        return body.toByteArray();
    }

    private static byte[] decodeCompressedPacket(byte[] packet) throws Exception {
        VarInt dataLength = readVarInt(packet, 0);
        if (dataLength == null) throw new IllegalStateException("Incomplete compressed Minecraft packet");
        int offset = dataLength.bytes;
        if (dataLength.value == 0) {
            return java.util.Arrays.copyOfRange(packet, offset, packet.length);
        }
        if (dataLength.value < 0 || dataLength.value > MAX_FRAME_BYTES) {
            throw new IllegalStateException("Invalid uncompressed Minecraft packet length: " + dataLength.value);
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(packet, offset, packet.length - offset);
            byte[] result = new byte[dataLength.value];
            int written = inflater.inflate(result);
            if (written != result.length || !inflater.finished()) {
                throw new IllegalStateException("Minecraft compressed packet length mismatch");
            }
            return result;
        } finally {
            inflater.end();
        }
    }

    private static void writeFrame(ByteArrayOutputStream output, byte[] packet) {
        writeVarInt(output, packet.length);
        output.write(packet, 0, packet.length);
    }

    private static void writeVarInt(ByteArrayOutputStream output, int value) {
        while ((value & 0xFFFFFF80) != 0) {
            output.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        output.write(value);
    }

    private static VarInt readVarInt(byte[] bytes, int offset) {
        int value = 0;
        for (int i = 0; i < 5; i++) {
            if (offset + i >= bytes.length) return null;
            int current = bytes[offset + i] & 0xFF;
            value |= (current & 0x7F) << (i * 7);
            if ((current & 0x80) == 0) return new VarInt(value, i + 1);
        }
        throw new IllegalStateException("Minecraft VarInt is too large");
    }

    private record VarInt(int value, int bytes) {}

    private static final class FrameDecoder {
        private byte[] pending = new byte[0];

        synchronized List<byte[]> accept(byte[] incoming, Predicate<byte[]> stopAfterPacket) {
            byte[] combined = new byte[pending.length + incoming.length];
            System.arraycopy(pending, 0, combined, 0, pending.length);
            System.arraycopy(incoming, 0, combined, pending.length, incoming.length);

            List<byte[]> packets = new ArrayList<>();
            int offset = 0;
            while (offset < combined.length) {
                VarInt frameLength = readVarInt(combined, offset);
                if (frameLength == null) break;
                if (frameLength.value < 0 || frameLength.value > MAX_FRAME_BYTES) {
                    throw new IllegalStateException("Invalid Minecraft frame length: " + frameLength.value);
                }
                int bodyStart = offset + frameLength.bytes;
                if (combined.length - bodyStart < frameLength.value) break;
                byte[] packet = java.util.Arrays.copyOfRange(combined, bodyStart, bodyStart + frameLength.value);
                packets.add(packet);
                offset = bodyStart + frameLength.value;
                if (stopAfterPacket.test(packet)) break;
            }
            pending = java.util.Arrays.copyOfRange(combined, offset, combined.length);
            return packets;
        }

        synchronized byte[] drainPending() {
            byte[] result = pending;
            pending = new byte[0];
            return result;
        }
    }
}
