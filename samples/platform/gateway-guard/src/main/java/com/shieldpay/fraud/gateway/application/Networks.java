package com.shieldpay.fraud.gateway.application;

import java.net.InetAddress;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Addresses as numbers. Takes only literal addresses, so nothing here asks a name server. An address that cannot be read
 * (none, a name, a port attached) belongs to no network, and all such requests share one counter: refused, never an error.
 */
public final class Networks {

    private Networks() {}

    /** An IPv4 address, or the network of an IPv6 address: one customer owns all addresses of it. */
    static String group(String address, int ipv6Prefix) {
        return bytes(address).map(b -> b.length == 4 ? address : HexFormat.of().formatHex(b, 0, ipv6Prefix / 8)).orElse(UNREADABLE);
    }

    /** The one counter of all requests whose address cannot be read. */
    static final String UNREADABLE = "unreadable";

    public static boolean contains(String network, String address) {
        String[] parts = network.split("/");
        Optional<byte[]> net = bytes(parts[0]);
        Optional<byte[]> own = bytes(address);
        if (net.isEmpty() || own.isEmpty() || net.get().length != own.get().length) {
            return false;
        }
        byte[] a = net.get();
        byte[] b = own.get();
        int bits = Integer.parseInt(parts[1]);
        for (int i = 0; i < bits; i++) {
            int mask = 0x80 >> i % 8;
            if ((a[i / 8] & mask) != (b[i / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    private static Optional<byte[]> bytes(String address) {
        try {
            return Optional.of(InetAddress.ofLiteral(address).getAddress());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
