package com.shieldpay.fraud.gateway.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The registered clients of configs/gateway/clients.yaml. */
public final class Clients {

    public record ApiKey(String sha256, List<String> networks, LocalDate expires) {}

    public record Client(String id, String contract, Set<String> markets, Optional<ApiKey> apiKey) {}

    private final Map<String, Client> byId = new HashMap<>();
    private final Map<String, Client> byKey = new HashMap<>();

    public Clients(List<Client> clients) {
        for (Client c : clients) {
            if (byId.put(c.id(), c) != null) {
                throw new IllegalArgumentException("client " + c.id() + " is registered twice");
            }
            c.apiKey().ifPresent(k -> {
                if (k.networks().isEmpty() || byKey.put(k.sha256(), c) != null) {
                    throw new IllegalArgumentException("the API key of " + c.id() + " needs its networks and must be unique");
                }
            });
        }
    }

    public Optional<Client> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** Looks the key up by its hash, so the time of a wrong guess says nothing about the right key. */
    Optional<Client> withKey(String key, String address, LocalDate today) {
        return Optional.ofNullable(byKey.get(sha256(key))).filter(c -> {
            ApiKey k = c.apiKey().orElseThrow();
            return !today.isAfter(k.expires()) && k.networks().stream().anyMatch(n -> Networks.contains(n, address));
        });
    }

    /** The clients that still send an API key and need a token from the gateway. */
    public List<Client> legacy() {
        return byKey.values().stream().toList();
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
