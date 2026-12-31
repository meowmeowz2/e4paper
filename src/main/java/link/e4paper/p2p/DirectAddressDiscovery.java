package link.e4paper.p2p;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Discovers local and globally-routable addresses for the Iroh UDP socket. */
final class DirectAddressDiscovery {
    private DirectAddressDiscovery() {}

    record Report(List<DirectCandidate> candidates, boolean hasGlobalIpv6,
                  boolean hasPublicIpv4, boolean hasLanIpv4, boolean likelyCgnat) {
        String summary() {
            return String.format("globalIpv6=%s, publicIpv4=%s, lanIpv4=%s, likelyCgnat=%s, total=%d",
                    hasGlobalIpv6, hasPublicIpv4, hasLanIpv4, likelyCgnat, candidates.size());
        }
    }

    static List<DirectCandidate> discover(int port) {
        return discoverReport(port).candidates();
    }

    static Report discoverReport(int port) {
        int effectivePort = port > 0 && port <= 65535 ? port : 25565;
        Set<DirectCandidate> unique = new LinkedHashSet<>();
        boolean hasGlobalIpv6 = false;
        boolean hasPublicIpv4 = false;
        boolean hasLanIpv4 = false;
        boolean likelyCgnat = false;

        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                try {
                    if (!iface.isUp() || iface.isLoopback() || iface.isVirtual()) continue;
                } catch (Throwable ignored) {
                    continue;
                }

                Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses != null && addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                            || address.isMulticastAddress() || address.isAnyLocalAddress()) continue;

                    if (address instanceof Inet6Address v6) {
                        if (DirectCandidate.isGlobalIpv6(v6)) {
                            hasGlobalIpv6 = true;
                            unique.add(DirectCandidate.address(DirectCandidate.Type.IPV6_GLOBAL, v6, effectivePort));
                        } else if (isUniqueLocalIpv6(v6)) {
                            unique.add(DirectCandidate.address(DirectCandidate.Type.LAN, v6, effectivePort));
                        }
                    } else if (address instanceof Inet4Address v4) {
                        byte[] bytes = v4.getAddress();
                        if (isCgnat(bytes)) {
                            likelyCgnat = true;
                        } else if (DirectCandidate.isPublicIpv4(v4)) {
                            hasPublicIpv4 = true;
                            unique.add(DirectCandidate.address(DirectCandidate.Type.IPV4_PUBLIC, v4, effectivePort));
                        } else if (v4.isSiteLocalAddress()) {
                            hasLanIpv4 = true;
                            unique.add(DirectCandidate.address(DirectCandidate.Type.LAN, v4, effectivePort));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        List<DirectCandidate> sorted = new ArrayList<>(unique);
        Collections.sort(sorted);
        return new Report(List.copyOf(sorted), hasGlobalIpv6, hasPublicIpv4, hasLanIpv4, likelyCgnat);
    }

    private static boolean isUniqueLocalIpv6(Inet6Address address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    private static boolean isCgnat(byte[] bytes) {
        if (bytes == null || bytes.length != 4) return false;
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        return first == 100 && second >= 64 && second <= 127;
    }
}
