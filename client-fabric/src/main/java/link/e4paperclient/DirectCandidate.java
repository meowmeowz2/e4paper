package link.e4paperclient;

import java.net.InetSocketAddress;
import java.util.Objects;

public record DirectCandidate(Type type, String host, int port, long timestamp) {
    public enum Type {
        LAN(100), IPV6_GLOBAL(90), IPV4_PUBLIC(80), IPV4_PCP(75),
        IPV4_NAT_PMP(72), IPV4_UPNP(70), IPV4_STUN(65), IROH_TICKET(50);

        private final int priority;
        Type(int priority) { this.priority = priority; }
        public int priority() { return priority; }
    }

    public DirectCandidate {
        Objects.requireNonNull(type, "type");
        if (type != Type.IROH_TICKET) {
            if (host == null || host.isBlank()) throw new IllegalArgumentException("host is empty");
            if (port < 1 || port > 65535) throw new IllegalArgumentException("invalid port");
        }
    }

    public static DirectCandidate address(Type type, String host, int port, long timestamp) {
        return new DirectCandidate(type, host, port, timestamp);
    }

    public InetSocketAddress socketAddress() {
        return host == null ? null : new InetSocketAddress(host, port);
    }
}
