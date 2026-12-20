package com.shieldpay.fraud.card;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The versions of one HMAC key. The current one gives names, the others only recognise. During a change the new version is
 * first given to all pods and becomes the current one later. Otherwise a new card that reaches an old and a new pod would
 * get two names. An old version is removed at the end of the overlap (configs/security/data-protection.yaml).
 */
public final class Keyring {

    private static final int MIN_BYTES = 32;

    private final Map<Integer, SecretKeySpec> currentFirst = new LinkedHashMap<>();

    public Keyring(int current, Map<Integer, byte[]> versions) {
        if (!versions.containsKey(current)) {
            throw new IllegalArgumentException("the current key version is missing");
        }
        Stream.concat(Stream.of(current), versions.keySet().stream().filter(v -> v != current).sorted(Comparator.reverseOrder())).forEach(version -> {
            byte[] key = versions.get(version);
            if (key.length < MIN_BYTES) {
                throw new IllegalArgumentException("key version " + version + " is shorter than 256 bit");
            }
            currentFirst.put(version, new SecretKeySpec(key, "HmacSHA256"));
        });
    }

    /** Reads {@code {"current": 1, "keys": {"1": "base64", "2": "base64"}}}, which the Vault agent writes to a file system in memory. */
    public static Keyring read(Path file) {
        try {
            Map<Integer, byte[]> versions = new TreeMap<>();
            JsonNode json = JsonMapper.shared().readTree(Files.readString(file));
            for (Map.Entry<String, JsonNode> e : json.get("keys").properties()) {
                versions.put(Integer.valueOf(e.getKey()), Base64.getDecoder().decode(e.getValue().asString()));
            }
            return new Keyring(json.get("current").asInt(), versions);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("the key file " + file + " cannot be used"); // no cause: it could quote the file
        }
    }

    /** The hash with the current key. */
    public String hash(String kind, String value) {
        return hash(currentFirst.entrySet().iterator().next(), kind, value);
    }

    /** The hashes with all keys, the current one first. */
    public List<String> hashes(String kind, String value) {
        List<String> all = new ArrayList<>();
        currentFirst.entrySet().forEach(e -> all.add(hash(e, kind, value)));
        return all;
    }

    /** The kind is part of the input. An address and a card with the same text never get the same hash. */
    private static String hash(Map.Entry<Integer, SecretKeySpec> key, String kind, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key.getValue());
            mac.update(kind.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return "k" + key.getKey() + "_" + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA-256 is missing", e);
        }
    }

    @Override
    public String toString() {
        return "Keyring" + currentFirst.keySet();
    }
}
