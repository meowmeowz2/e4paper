package link.e4paper.p2p;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Objects;

final class DirectCandidate implements Comparable<DirectCandidate> {
    enum Type {
        LAN(100), IPV6_GLOBAL(90), IPV4_PUBLIC(80), IPV4_PCP(75), IPV4_NAT_PMP(72), IPV4_UPNP(70), IPV4_STUN(65);
        final int priority;
        Type(int priority) { this.priority = priority; }
    }

    private final Type type;
    private final String host;
    private final int port;
    private final long createdAtMs;

    private DirectCandidate(Type type, String host, int port, long createdAtMs) {
        this.type = Objects.requireNonNull(type, "type");
        this.host = host;
        this.port = port;
        this.createdAtMs = createdAtMs;
    }

    static DirectCandidate address(Type type, InetAddress address, int port) {
        if (address == null || port < 1 || port > 65535) throw new IllegalArgumentException("Invalid candidate");
        return new DirectCandidate(type, stripZoneId(address.getHostAddress()), port, System.currentTimeMillis());
    }

    static DirectCandidate address(Type type, String host, int port, long createdAtMs) {
        if (host == null || host.isBlank() || port < 1 || port > 65535) throw new IllegalArgumentException("Invalid candidate");
        return new DirectCandidate(type, stripZoneId(stripBrackets(host.trim())), port, createdAtMs);
    }

    Type type() { return type; }
    String host() { return host; }
    int port() { return port; }
    long createdAtMs() { return createdAtMs; }
    boolean isIpv6() { return host.contains(":"); }

    String socketAddress() {
        return isIpv6() ? "[" + host + "]:" + port : host + ":" + port;
    }

    @Override public int compareTo(DirectCandidate other) {
        int priority = Integer.compare(other.type.priority, type.priority);
        return priority != 0 ? priority : Long.compare(other.createdAtMs, createdAtMs);
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof DirectCandidate c)) return false;
        return port == c.port && type == c.type && host.equals(c.host);
    }

    @Override public int hashCode() { return Objects.hash(type, host, port); }

    static String stripZoneId(String host) {
        int pct = host.indexOf('%');
        return pct >= 0 ? host.substring(0, pct) : host;
    }

    static String stripBrackets(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    static boolean isGlobalIpv6(InetAddress address) {
        if (!(address instanceof Inet6Address v6)) return false;
        byte[] bytes = v6.getAddress();
        boolean mapped = true;
        for (int i = 0; i < 10; i++) if (bytes[i] != 0) mapped = false;
        mapped &= (bytes[10] == 0 && bytes[11] == 0)
                || ((bytes[10] & 255) == 255 && (bytes[11] & 255) == 255);
        return !v6.isLoopbackAddress() && !v6.isLinkLocalAddress() && !v6.isMulticastAddress()
                && !v6.isSiteLocalAddress() && !v6.isAnyLocalAddress()
                && (bytes[0] & 0xfe) != 0xfc && !mapped;
    }

    static boolean isPublicIpv4(InetAddress address) {
        if (!(address instanceof Inet4Address v4)) return false;
        byte[] b = v4.getAddress();
        int first = b[0] & 255, second = b[1] & 255;
        boolean cgnat = first == 100 && second >= 64 && second <= 127;
        boolean reserved = first == 0 || (first == 198 && (second == 18 || second == 19)) || first >= 240;
        return !v4.isLoopbackAddress() && !v4.isLinkLocalAddress() && !v4.isMulticastAddress()
                && !v4.isSiteLocalAddress() && !v4.isAnyLocalAddress() && !cgnat && !reserved;
    }
}
