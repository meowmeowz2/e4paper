package link.e4paperclient;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Guest-side orchestration over the shared e4all invite and signaling services.
 * The returned Iroh stream still needs to be attached to Minecraft's Netty pipeline.
 */
public final class GuestJoinCoordinator implements AutoCloseable {
    private static final long SIGNALING_WAIT_MS = 8_000L;
    private static final long CONNECT_TIMEOUT_MS = 20_000L;

    private final InviteCodeClient invites;
    private final SignalingClient signaling;
    private final ExecutorService executor = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "e4paperclient-join");
        thread.setDaemon(true);
        return thread;
    });

    public GuestJoinCoordinator() {
        this(new InviteCodeClient(), new SignalingClient());
    }

    public GuestJoinCoordinator(InviteCodeClient invites, SignalingClient signaling) {
        this.invites = invites;
        this.signaling = signaling;
    }

    public CompletableFuture<IrohTransport.StreamHandle> connect(String input) {
        return CompletableFuture.supplyAsync(() -> {
            IrohTransport transport = null;
            try {
                ConnectionCode.Parsed parsed = ConnectionCode.parse(input);
                if (!parsed.valid()) throw new IllegalArgumentException(parsed.error());

                String inviteSessionId = null;
                if (parsed.kind() == ConnectionCode.Kind.SHORT_INVITE) {
                    InviteCodeClient.ResolvedInvite resolved = invites.resolve(parsed.shortCode());
                    inviteSessionId = resolved.sessionId();
                    parsed = ConnectionCode.parse(resolved.ticket());
                    if (!parsed.valid()) {
                        throw new IllegalStateException("The invite service returned an invalid long connection code.");
                    }
                }

                transport = new IrohTransport();
                List<DirectCandidate> hostCandidates = new ArrayList<>(parsed.candidates());
                String sessionId = parsed.sessionId() != null ? parsed.sessionId() : inviteSessionId;

                if (sessionId != null && !sessionId.isBlank()) {
                    String peerId = createPeerId();
                    List<DirectCandidate> localCandidates = transport.discoverCandidates();
                    signaling.publishCandidates(sessionId, "guest", peerId, localCandidates);

                    SignalingClient.ReadySignal ready =
                            signaling.signalReadyRecord(sessionId, "guest", peerId);
                    long delay = Math.max(0L, ready.punchAtMs()
                            - (ready.serverNowMs() > 0L ? ready.serverNowMs() : System.currentTimeMillis()));
                    long localPunchAt = System.currentTimeMillis() + delay;

                    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SIGNALING_WAIT_MS);
                    while (hostCandidates.isEmpty() && System.nanoTime() < deadline) {
                        SignalingClient.Snapshot snapshot = signaling.fetchSnapshot(sessionId, "host", peerId);
                        hostCandidates.addAll(snapshot.candidates());
                        if (hostCandidates.isEmpty()) Thread.sleep(200L);
                    }
                    if (!hostCandidates.isEmpty()) {
                        transport.punchPeers(hostCandidates, localPunchAt)
                                .get(3, TimeUnit.SECONDS);
                    } else {
                        E4PaperClient.LOGGER.warn(
                                "No host candidates arrived from the shared e4all signaling service; trying the Iroh ticket directly.");
                    }
                }

                return transport.connect(parsed.ticket(), hostCandidates)
                        .get(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (Exception error) {
                if (transport != null) transport.close();
                throw new CompletionException(error);
            }
        }, executor);
    }

    private static String createPeerId() {
        byte[] bytes = new byte[12];
        new SecureRandom().nextBytes(bytes);
        return "p_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
