package com.shieldpay.fraud.card;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.text.Normalizer;
import java.util.Locale;

/** Keyed hashes of personal values. The same person must get the same hash, so the spelling is made uniform first. */
public final class PersonalValues {

    private final Keyring keys;

    public PersonalValues(Keyring keys) {
        this.keys = keys;
    }

    public String ip(String address) {
        return keys.hash("ip", canonicalIp(address));
    }

    public String vpa(String address) {
        return keys.hash("vpa", address.strip().toLowerCase(Locale.ROOT));
    }

    public String device(String id) {
        return keys.hash("device", id.strip());
    }

    /** The address without the customer's way of writing it. customer-profile must use the same rule for home addresses. */
    public String address(String line1, String line2, String postalCode, String country) {
        return keys.hash("address", words(line1 + " " + line2) + "|" + words(postalCode).replace(" ", "") + "|" + country.toUpperCase(Locale.ROOT));
    }

    private static String words(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
    }

    /** One spelling per address; IPv6 has many. Names are refused, because looking them up would call a server. */
    static String canonicalIp(String address) {
        String a = address.strip();
        if (!a.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*")) {
            throw new IllegalArgumentException("not an IP address");
        }
        try {
            return InetAddress.getByName(a).getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("not an IP address");
        }
    }
}
