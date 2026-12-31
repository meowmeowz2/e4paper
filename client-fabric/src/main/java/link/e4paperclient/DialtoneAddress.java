package link.e4paperclient;

import java.net.InetAddress;
import java.net.InetSocketAddress;

/** Internal address used to carry an e4all Iroh ticket through Minecraft's resolver. */
public final class DialtoneAddress extends InetSocketAddress {
    public final String ticket;
    public DialtoneAddress(String ticket) {
        super(InetAddress.getLoopbackAddress(), 0);
        if (ticket == null || ticket.isBlank()) throw new IllegalArgumentException("ticket is empty");
        this.ticket = ticket;
    }
    @Override public String toString() { return ticket; }
}
