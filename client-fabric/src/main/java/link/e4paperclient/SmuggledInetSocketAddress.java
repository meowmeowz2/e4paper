package link.e4paperclient;

import java.net.InetSocketAddress;
import java.util.List;

/** Marker address used by the resolver to smuggle a ticket and peer candidates into Connection.connect. */
public final class SmuggledInetSocketAddress extends InetSocketAddress {
    public final String ticket;
    public final List<DirectCandidate> candidates;
    public SmuggledInetSocketAddress(String ticket, List<DirectCandidate> candidates) {
        super("127.0.0.1", 25565);
        this.ticket = ticket;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }
}
