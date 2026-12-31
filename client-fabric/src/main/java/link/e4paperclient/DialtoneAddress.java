package link.e4paperclient;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

/** Internal address carrying the original e4all invite into the Iroh transport. */
public final class DialtoneAddress extends InetSocketAddress {
    public final String ticket;
    public final List<DirectCandidate> candidates;
    public final String connectInput;
    public DialtoneAddress(String ticket) { this(ticket, List.of(), ticket); }
    public DialtoneAddress(String ticket, List<DirectCandidate> candidates) { this(ticket, candidates, ticket); }
    public DialtoneAddress(String ticket, List<DirectCandidate> candidates, String connectInput) {
        super(InetAddress.getLoopbackAddress(), 0);
        if (ticket == null || ticket.isBlank()) throw new IllegalArgumentException("ticket is empty");
        this.ticket = ticket;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
        this.connectInput = connectInput == null || connectInput.isBlank() ? ticket : connectInput;
    }
    @Override public String toString() { return ticket; }
}
