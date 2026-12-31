package link.e4paperclient.mixin;

import link.e4paperclient.ConnectionCode;
import link.e4paperclient.InviteCodeClient;
import link.e4paperclient.SmuggledInetSocketAddress;
import link.e4paperclient.TicketSmuggler;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddressResolver;
import net.minecraft.client.multiplayer.resolver.ServerRedirectHandler;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;

@Mixin(ServerNameResolver.class)
public class ServerNameResolverMixin {
    @ModifyArg(method = "<clinit>",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/resolver/ServerNameResolver;<init>(Lnet/minecraft/client/multiplayer/resolver/ServerAddressResolver;Lnet/minecraft/client/multiplayer/resolver/ServerRedirectHandler;Lnet/minecraft/client/multiplayer/resolver/AddressCheck;)V"),
            index = 1, require = 0)
    private static ServerRedirectHandler e4paper$redirect(ServerRedirectHandler original) {
        return address -> {
            TicketSmuggler smuggler = (TicketSmuggler)(Object)address;
            if (smuggler.e4paper$getTicket() != null) return Optional.of(address);
            ConnectionCode.Parsed parsed = ConnectionCode.parse(address.getHost());
            if (parsed.kind() == ConnectionCode.Kind.LONG_DIRECT && parsed.valid()) {
                smuggler.e4paper$setTicket(parsed.ticket(), parsed.candidates(), address.getHost());
                return Optional.of(address);
            }
            if (parsed.kind() == ConnectionCode.Kind.SHORT_INVITE) {
                try {
                    InviteCodeClient.ResolvedInvite invite = new InviteCodeClient().resolve(parsed.shortCode());
                    ConnectionCode.Parsed resolved = ConnectionCode.parse(invite.ticket());
                    if (resolved.kind() == ConnectionCode.Kind.LONG_DIRECT && resolved.valid()) {
                        smuggler.e4paper$setTicket(resolved.ticket(), resolved.candidates(), parsed.shortCode());
                        return Optional.of(address);
                    }
                } catch (Exception error) {
                    link.e4paperclient.E4PaperClient.LOGGER.warn("Could not resolve e4all invite code {}", parsed.shortCode(), error);
                }
            }
            return original.lookupRedirect(address);
        };
    }

    @Redirect(method = "resolveAddress",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/resolver/ServerAddressResolver;resolve(Lnet/minecraft/client/multiplayer/resolver/ServerAddress;)Ljava/util/Optional;"),
            require = 0)
    private Optional<ResolvedServerAddress> e4paper$smuggle(ServerAddressResolver resolver, ServerAddress address) {
        TicketSmuggler smuggler = (TicketSmuggler)(Object)address;
        String ticket = smuggler.e4paper$getTicket();
        if (ticket == null || ticket.isBlank()) return resolver.resolve(address);
        InetSocketAddress socket = new SmuggledInetSocketAddress(ticket, smuggler.e4paper$getCandidates(), smuggler.e4paper$getConnectInput());
        return Optional.of(ResolvedServerAddress.from(socket));
    }
}
