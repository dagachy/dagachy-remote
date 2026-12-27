package com.dagachy.tailremote;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

final class Net {
    /** Tailscale's 100.64.0.0/10 range. */
    static boolean isTailnet(InetAddress a) {
        byte[] b = a.getAddress();
        return a instanceof Inet4Address && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
    }

    /**
     * This device's Tailscale address, or null. Only VPN (tun) interfaces count:
     * mobile carriers hand out the same CGNAT range on their own interfaces.
     */
    static String tailnetAddress() {
        try {
            for (NetworkInterface i : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!i.isUp() || !i.getName().startsWith("tun")) continue;
                for (InetAddress a : Collections.list(i.getInetAddresses()))
                    if (isTailnet(a)) return a.getHostAddress();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
