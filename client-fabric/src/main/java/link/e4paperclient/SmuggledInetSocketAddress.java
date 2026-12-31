package link.e4paperclient;

import java.net.InetSocketAddress;
import java.util.List;

public final class SmuggledInetSocketAddress extends InetSocketAddress {
    public final String ticket;
    public final List<DirectCandidate> candidates;
    public final String connectInput;
    public SmuggledInetSocketAddress(String ticket, List<DirectCandidate> candidates, String connectInput) {
        super("127.0.0.1", 25565);
        this.ticket = ticket;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
        this.connectInput = connectInput == null || connectInput.isBlank() ? ticket : connectInput;
    }
}
