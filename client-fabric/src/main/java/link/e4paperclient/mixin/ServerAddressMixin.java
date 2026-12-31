package link.e4paperclient.mixin;

import link.e4paperclient.ConnectionCode;
import link.e4paperclient.TicketSmuggler;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerAddress.class)
public class ServerAddressMixin implements TicketSmuggler {
    @Unique private String e4paper$ticket;
    @Override public void e4paper$setTicket(String ticket) { e4paper$ticket = ticket; }
    @Override public String e4paper$getTicket() { return e4paper$ticket; }

    @Inject(method = "parseString", at = @At("RETURN"), require = 0)
    private static void e4paper$captureRawTicket(String input, CallbackInfoReturnable<ServerAddress> cir) {
        ServerAddress address = cir.getReturnValue();
        if (address == null || input == null) return;
        ConnectionCode.Parsed parsed = ConnectionCode.parse(input);
        if (parsed.kind() == ConnectionCode.Kind.LONG_DIRECT && parsed.valid()) {
            ((TicketSmuggler)(Object)address).e4paper$setTicket(parsed.ticket());
        }
    }
}
