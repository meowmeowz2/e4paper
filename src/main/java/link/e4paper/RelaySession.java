package link.e4paper;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.*;
import io.netty.handler.codec.ByteToMessageCodec;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.incubator.codec.quic.*;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * e4mc QUIC relay client. Incoming relay streams are bridged to the local
 * Paper TCP listener. No Iroh/Dialtone/P2P transport is created here.
 */
final class RelaySession {
    private static final Gson GSON = new Gson();
    private static final int MAX_IDLE_SECONDS = 30;

    private final E4PaperPlugin plugin;
    private final String localHost;
    private final int localPort;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build();

    private volatile String state = "starting";
    private volatile String assignedDomain;
    private volatile EventLoopGroup group;
    private volatile Channel datagram;
    private volatile QuicChannel quic;
    private volatile QuicStreamChannel control;
    private volatile ScheduledFuture<?> keepalive;

    RelaySession(E4PaperPlugin plugin, String localHost, int localPort) {
        this.plugin = plugin;
        this.localHost = localHost;
        this.localPort = localPort;
    }

    boolean isRunning() {
        return !stopped.get() && !state.startsWith("failed") && !"stopped".equals(state);
    }

    String status() {
        return assignedDomain == null ? state : state + " (" + assignedDomain + ")";
    }

    void startAsync() {
        Thread thread = new Thread(this::start, "e4paper-relay-start");
        thread.setDaemon(true);
        thread.start();
    }

    private void start() {
        try {
            Relay relay = resolveRelay();
            group = new NioEventLoopGroup(1, r -> {
                Thread t = new Thread(r, "e4paper-quic");
                t.setDaemon(true);
                return t;
            });
            QuicSslContext ssl = QuicSslContextBuilder.forClient()
                    .applicationProtocols("quiclime")
                    .build();
            ChannelHandler codec = new QuicClientCodecBuilder()
                    .sslContext(ssl)
                    .sslEngineProvider(channel -> ssl.newEngine(channel.alloc(), relay.host, relay.port))
                    .initialMaxStreamsBidirectional(512)
                    .maxIdleTimeout(MAX_IDLE_SECONDS, TimeUnit.SECONDS)
                    .initialMaxData(1L << 40)
                    .initialMaxStreamDataBidirectionalLocal(1_250_000)
                    .initialMaxStreamDataBidirectionalRemote(1_250_000)
                    .initialMaxStreamDataUnidirectional(1_250_000)
                    .build();

            Bootstrap bootstrap = new Bootstrap().group(group).channel(NioDatagramChannel.class).handler(codec);
            bootstrap.bind(0).addListener((ChannelFutureListener) bound -> {
                if (!bound.isSuccess()) {
                    fail("Could not bind UDP socket", bound.cause());
                    return;
                }
                datagram = bound.channel();
                try {
                    InetAddress address = InetAddress.getByName(relay.host);
                    QuicChannel.newBootstrap((io.netty.channel.socket.DatagramChannel) datagram)
                            .streamHandler(new ChannelInitializer<QuicStreamChannel>() {
                                @Override protected void initChannel(QuicStreamChannel stream) {
                                    stream.config().setAllowHalfClosure(false);
                                    stream.pipeline().addLast(new RelayStreamBridge());
                                }
                            })
                            .handler(new ChannelInboundHandlerAdapter() {
                                @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                                    plugin.getLogger().warning("QUIC relay error: " + cause);
                                    fail("Relay connection failed", cause);
                                }
                                @Override public void channelInactive(ChannelHandlerContext ctx) {
                                    if (!stopped.get()) fail("Relay connection closed.");
                                }
                            })
                            .remoteAddress(new InetSocketAddress(address, relay.port))
                            .connect().addListener((io.netty.util.concurrent.Future<QuicChannel> connected) -> {
                                if (!connected.isSuccess()) {
                                    fail("Could not connect to relay", connected.cause());
                                    return;
                                }
                                quic = connected.getNow();
                                openControlStream();
                            });
                } catch (Throwable error) {
                    fail("Relay setup failed", error);
                }
            });
        } catch (Throwable error) {
            fail("Could not start relay", error);
        }
    }

    private void openControlStream() {
        QuicChannel channel = quic;
        if (channel == null || stopped.get()) return;
        channel.createStream(QuicStreamType.BIDIRECTIONAL, new ChannelInitializer<QuicStreamChannel>() {
            @Override protected void initChannel(QuicStreamChannel ch) {
                ch.pipeline().addLast(new ControlCodec(), new SimpleChannelInboundHandler<JsonObject>() {
                    @Override protected void channelRead0(ChannelHandlerContext ctx, JsonObject message) {
                        handleControl(message);
                    }
                });
            }
        }).addListener((io.netty.util.concurrent.Future<QuicStreamChannel> created) -> {
            if (!created.isSuccess()) {
                fail("Could not open relay control stream", created.cause());
                return;
            }
            control = created.getNow();
            control.writeAndFlush(message("probe_capabilities"));
            control.writeAndFlush(message("request_domain_assignment"));
            keepalive = control.eventLoop().scheduleAtFixedRate(() -> {
                QuicStreamChannel current = control;
                if (current != null && current.isActive()) current.writeAndFlush(message("probe_capabilities"));
            }, 15, 15, TimeUnit.SECONDS);
            state = "connected; awaiting domain";
            plugin.getLogger().info("Connected to e4mc relay " + channel.remoteAddress());
        });
    }

    private void handleControl(JsonObject msg) {
        String kind = msg.has("kind") ? msg.get("kind").getAsString() : "";
        if ("domain_assignment_complete".equals(kind) && msg.has("domain")) {
            assignedDomain = msg.get("domain").getAsString();
            state = "started";
            plugin.getLogger().info("Relay assigned public address: " + assignedDomain);
            plugin.getServer().getScheduler().runTask(plugin, () -> plugin.onDomainAssigned(assignedDomain));
        } else if ("request_message_broadcast".equals(kind) && msg.has("message")) {
            String text = msg.get("message").getAsString();
            plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().broadcastMessage(text));
        }
    }

    private final class RelayStreamBridge extends ChannelInboundHandlerAdapter {
        private volatile Channel local;

        @Override public void channelActive(ChannelHandlerContext ctx) {
            ctx.channel().config().setAutoRead(false);
            Bootstrap bootstrap = new Bootstrap().group(group).channel(NioSocketChannel.class)
                    .option(ChannelOption.TCP_NODELAY, true)
                    .handler(new ChannelInboundHandlerAdapter() {
                        @Override public void channelActive(ChannelHandlerContext localCtx) {
                            local = localCtx.channel();
                            ctx.channel().config().setAutoRead(true);
                        }
                        @Override public void channelRead(ChannelHandlerContext localCtx, Object message) {
                            if (ctx.channel().isActive()) ctx.writeAndFlush(message);
                            else io.netty.util.ReferenceCountUtil.release(message);
                        }
                        @Override public void channelInactive(ChannelHandlerContext localCtx) {
                            if (ctx.channel().isOpen()) ctx.close();
                        }
                        @Override public void exceptionCaught(ChannelHandlerContext localCtx, Throwable cause) {
                            localCtx.close();
                            if (ctx.channel().isOpen()) ctx.close();
                        }
                    });
            bootstrap.connect(localHost, localPort).addListener((ChannelFutureListener) connected -> {
                if (!connected.isSuccess()) {
                    plugin.getLogger().warning("Could not connect incoming relay player to local server: " + connected.cause());
                    ctx.close();
                    return;
                }
                local = connected.channel();
                ctx.read();
            });
        }

        @Override public void channelRead(ChannelHandlerContext ctx, Object message) {
            Channel target = local;
            if (target != null && target.isActive()) target.writeAndFlush(message);
            else io.netty.util.ReferenceCountUtil.release(message);
        }

        @Override public void channelInactive(ChannelHandlerContext ctx) {
            Channel target = local;
            if (target != null) target.close();
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            Channel target = local;
            if (target != null) target.close();
            ctx.close();
        }
    }

    private static JsonObject message(String kind) {
        JsonObject object = new JsonObject();
        object.addProperty("kind", kind);
        return object;
    }

    private static final class ControlCodec extends ByteToMessageCodec<JsonObject> {
        @Override protected void encode(ChannelHandlerContext ctx, JsonObject msg, ByteBuf out) {
            byte[] bytes = GSON.toJson(msg).getBytes(StandardCharsets.UTF_8);
            writeVarInt(out, bytes.length);
            out.writeBytes(bytes);
        }
        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            in.markReaderIndex();
            int length = 0, shift = 0;
            byte current;
            do {
                if (!in.isReadable()) { in.resetReaderIndex(); return; }
                current = in.readByte();
                length |= (current & 0x7f) << shift;
                shift += 7;
                if (shift > 35) throw new IllegalStateException("Control message VarInt too large");
            } while ((current & 0x80) != 0);
            if (length < 0 || length > 1_048_576) throw new IllegalStateException("Invalid control message length");
            if (in.readableBytes() < length) { in.resetReaderIndex(); return; }
            byte[] bytes = new byte[length];
            in.readBytes(bytes);
            JsonObject json = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), JsonObject.class);
            if (json != null) out.add(json);
        }
        private static void writeVarInt(ByteBuf out, int value) {
            while ((value & ~0x7f) != 0) {
                out.writeByte((value & 0x7f) | 0x80);
                value >>>= 7;
            }
            out.writeByte(value);
        }
    }

    private Relay resolveRelay() throws Exception {
        if (!plugin.getConfig().getBoolean("relay.use-broker", true)) {
            return new Relay(plugin.getConfig().getString("relay.host", "test.e4mc.link"),
                    plugin.getConfig().getInt("relay.port", 25575));
        }
        String url = plugin.getConfig().getString("relay.broker-url", "https://broker.e4mc.link/getBestRelay");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IllegalStateException("Broker returned HTTP " + response.statusCode());
        Relay relay = GSON.fromJson(response.body(), Relay.class);
        if (relay == null || relay.host == null || relay.port <= 0) throw new IllegalStateException("Invalid relay response");
        return relay;
    }

    void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        state = "stopping";
        ScheduledFuture<?> task = keepalive;
        if (task != null) task.cancel(false);
        Channel controlChannel = control;
        if (controlChannel != null) controlChannel.close();
        QuicChannel quicChannel = quic;
        if (quicChannel != null) quicChannel.close();
        Channel udp = datagram;
        if (udp != null) udp.close();
        EventLoopGroup eventLoops = group;
        if (eventLoops != null) eventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        state = "stopped";
    }

    private void fail(String reason) {
        fail(reason, null);
    }

    /**
     * Records the complete exception chain in the server log. Keeping the
     * Throwable attached is important for native QUIC load/link failures,
     * whose useful details are usually nested in the stack trace.
     */
    private void fail(String reason, Throwable cause) {
        if (!stopped.compareAndSet(false, true)) return;
        String detail = cause == null ? reason
                : reason + " (" + cause.getClass().getName() + ": " + cause.getMessage() + ")";
        state = "failed: " + detail;
        if (cause == null) {
            plugin.getLogger().severe("e4paper: " + reason);
        } else {
            plugin.getLogger().log(Level.SEVERE, "e4paper: " + reason, cause);
        }
        ScheduledFuture<?> task = keepalive;
        if (task != null) task.cancel(false);
        Channel controlChannel = control;
        if (controlChannel != null) controlChannel.close();
        QuicChannel quicChannel = quic;
        if (quicChannel != null) quicChannel.close();
        Channel udp = datagram;
        if (udp != null) udp.close();
        EventLoopGroup eventLoops = group;
        if (eventLoops != null) eventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS);
    }

    private static final class Relay {
        String id;
        String host;
        int port;
        Relay(String host, int port) { this.host = host; this.port = port; }
    }
}
