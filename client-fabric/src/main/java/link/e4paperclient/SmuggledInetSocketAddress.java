package link.e4paperclient;

import java.net.InetSocketAddress;

/** Marker address used by the resolver to smuggle a ticket into Connection.connect. */
public final class SmuggledInetSocketAddress extends InetSocketAddress {
    public final String ticket;
    public SmuggledInetSocketAddress(String ticket) {
        super("127.0.0.1", 25565);
        this.ticket = ticket;
    }
}
