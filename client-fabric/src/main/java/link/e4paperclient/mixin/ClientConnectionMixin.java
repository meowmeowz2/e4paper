package link.e4paperclient.mixin;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelFuture;
import link.e4paperclient.DialtoneAddress;
import link.e4paperclient.DialtoneChannel;
import link.e4paperclient.SmuggledInetSocketAddress;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;

@Mixin(Connection.class)
public abstract class ClientConnectionMixin {
    @Unique private static final ThreadLocal<DialtoneAddress> e4paper$ticket = new ThreadLocal<>();

    @Inject(method = "connect", at = @At("HEAD"), require = 0)
    private static void e4paper$capture(InetSocketAddress address, @Coerce Object protocol,
                                        Connection connection, CallbackInfoReturnable<ChannelFuture> cir) {
        if (address instanceof SmuggledInetSocketAddress smuggled) e4paper$ticket.set(new DialtoneAddress(smuggled.ticket, smuggled.candidates, smuggled.connectInput));
        else e4paper$ticket.remove();
    }

    @ModifyArg(method = "connect",
            at = @At(value = "INVOKE", target = "Lio/netty/bootstrap/Bootstrap;channel(Ljava/lang/Class;)Lio/netty/bootstrap/AbstractBootstrap;"),
            require = 0)
    private static Class<?> e4paper$channel(Class<?> original) {
        return e4paper$ticket.get() == null ? original : DialtoneChannel.class;
    }

    @Redirect(method = "connect",
            at = @At(value = "INVOKE", target = "Lio/netty/bootstrap/Bootstrap;connect(Ljava/net/InetAddress;I)Lio/netty/channel/ChannelFuture;"),
            require = 0)
    private static ChannelFuture e4paper$connect(Bootstrap bootstrap, InetAddress host, int port) {
        DialtoneAddress ticket = e4paper$ticket.get();
        e4paper$ticket.remove();
        return ticket == null ? bootstrap.connect(host, port) : bootstrap.connect(ticket);
    }

    @Redirect(method = "connect",
            at = @At(value = "INVOKE", target = "Lio/netty/bootstrap/Bootstrap;connect(Ljava/net/SocketAddress;)Lio/netty/channel/ChannelFuture;"),
            require = 0)
    private static ChannelFuture e4paper$connectAddress(Bootstrap bootstrap, SocketAddress address) {
        DialtoneAddress ticket = e4paper$ticket.get();
        e4paper$ticket.remove();
        return ticket == null ? bootstrap.connect(address) : bootstrap.connect(ticket);
    }
}
