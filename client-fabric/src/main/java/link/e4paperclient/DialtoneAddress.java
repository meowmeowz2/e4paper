package link.e4paperclient;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

/** Internal address used to carry an e4all Iroh ticket through Minecraft's resolver. */
public final class DialtoneAddress extends InetSocketAddress {
    public final String ticket;
    public final List<DirectCandidate> candidates;
    public DialtoneAddress(String ticket) { this(ticket, List.of()); }
    public DialtoneAddress(String ticket, List<DirectCandidate> candidates) {
        super(InetAddress.getLoopbackAddress(), 0);
        if (ticket == null || ticket.isBlank()) throw new IllegalArgumentException("ticket is empty");
        this.ticket = ticket;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }
    @Override public String toString() { return ticket; }
}
