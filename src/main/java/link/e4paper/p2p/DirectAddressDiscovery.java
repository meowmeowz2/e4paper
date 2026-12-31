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

final class DirectAddressDiscovery {
    private DirectAddressDiscovery() {}

    static List<DirectCandidate> discover(int udpPort) {
        if (udpPort < 1 || udpPort > 65535) return List.of();
        Set<DirectCandidate> candidates = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                try {
                    if (!network.isUp() || network.isLoopback() || network.isVirtual()) continue;
                } catch (Exception ignored) {
                    continue;
                }
                Enumeration<InetAddress> addresses = network.getInetAddresses();
                while (addresses != null && addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                            || address.isMulticastAddress() || address.isAnyLocalAddress()) continue;

                    if (address instanceof Inet6Address v6 && DirectCandidate.isGlobalIpv6(v6)) {
                        candidates.add(DirectCandidate.address(DirectCandidate.Type.IPV6_GLOBAL, v6, udpPort));
                    } else if (address instanceof Inet4Address v4) {
                        if (DirectCandidate.isPublicIpv4(v4)) {
                            candidates.add(DirectCandidate.address(DirectCandidate.Type.IPV4_PUBLIC, v4, udpPort));
                        } else if (v4.isSiteLocalAddress()) {
                            candidates.add(DirectCandidate.address(DirectCandidate.Type.LAN, v4, udpPort));
                        }
                    } else if (address instanceof Inet6Address v6) {
                        byte[] bytes = v6.getAddress();
                        if ((bytes[0] & 0xfe) == 0xfc) {
                            candidates.add(DirectCandidate.address(DirectCandidate.Type.LAN, v6, udpPort));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        List<DirectCandidate> sorted = new ArrayList<>(candidates);
        Collections.sort(sorted);
        return List.copyOf(sorted);
    }
}
