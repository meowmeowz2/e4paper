package link.e4paperclient.mixin;

import link.e4paperclient.ConnectionCode;
import link.e4paperclient.DirectCandidate;
import link.e4paperclient.TicketSmuggler;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;

@Mixin(ServerAddress.class)
public class ServerAddressMixin implements TicketSmuggler {
    @Unique private String e4paper$ticket;
    @Unique private List<DirectCandidate> e4paper$candidates = List.of();
    @Unique private String e4paper$connectInput;
    @Override public void e4paper$setTicket(String ticket, List<DirectCandidate> candidates, String connectInput) {
        e4paper$ticket = ticket;
        e4paper$candidates = candidates == null ? List.of() : List.copyOf(candidates);
        e4paper$connectInput = connectInput;
    }
    @Override public String e4paper$getTicket() { return e4paper$ticket; }
    @Override public List<DirectCandidate> e4paper$getCandidates() { return e4paper$candidates; }
    @Override public String e4paper$getConnectInput() { return e4paper$connectInput; }

    @Inject(method = "parseString", at = @At("RETURN"), require = 0)
    private static void e4paper$captureRawTicket(String input, CallbackInfoReturnable<ServerAddress> cir) {
        ServerAddress address = cir.getReturnValue();
        if (address == null || input == null) return;
        ConnectionCode.Parsed parsed = ConnectionCode.parse(input);
        if (parsed.kind() == ConnectionCode.Kind.LONG_DIRECT && parsed.valid()) {
            ((TicketSmuggler)(Object)address).e4paper$setTicket(parsed.ticket(), parsed.candidates(), input);
        }
    }
}
