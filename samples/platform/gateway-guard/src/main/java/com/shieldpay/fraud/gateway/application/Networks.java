package com.shieldpay.fraud.gateway.application;

import java.net.InetAddress;
import java.util.HexFormat;

/** Addresses as numbers. Takes only literal addresses, so nothing here asks a name server. */
public final class Networks {

    private Networks() {}

    /** An IPv4 address, or the network of an IPv6 address: one customer owns all addresses of it. */
    static String group(String address, int ipv6Prefix) {
        byte[] b = bytes(address);
        return b.length == 4 ? address : HexFormat.of().formatHex(b, 0, ipv6Prefix / 8);
    }

    public static boolean contains(String network, String address) {
        String[] parts = network.split("/");
        byte[] a = bytes(parts[0]);
        byte[] b = bytes(address);
        int bits = Integer.parseInt(parts[1]);
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < bits; i++) {
            int mask = 0x80 >> i % 8;
            if ((a[i / 8] & mask) != (b[i / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    private static byte[] bytes(String address) {
        return InetAddress.ofLiteral(address).getAddress();
    }
}
