package com.shieldpay.fraud.gateway.adapter.out.identity;

import com.shieldpay.fraud.gateway.application.Clients.Client;
import com.shieldpay.fraud.gateway.application.LegacyTokens;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gets a token for every client that still uses an API key: OAuth 2.0 client credentials, with a JWT that the gateway signs
 * (private_key_jwt). {@link #refresh} runs on a schedule and replaces a token after half of its life, so no payment waits.
 */
public final class IdentityProviderTokens implements LegacyTokens {

    private static final Logger LOG = LoggerFactory.getLogger(IdentityProviderTokens.class);
    private static final Duration SAFETY = Duration.ofSeconds(10);

    private record Token(String value, Instant refreshAt, Instant expires) {}

    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final JsonMapper json = new JsonMapper();
    private final URI endpoint;
    private final PrivateKey key;
    private final List<Client> clients;
    private final Clock clock;

    public IdentityProviderTokens(URI endpoint, PrivateKey key, List<Client> clients, Clock clock) {
        this.endpoint = endpoint;
        this.key = key;
        this.clients = clients;
        this.clock = clock;
    }

    @Override
    public Optional<String> of(String clientId) {
        return Optional.ofNullable(tokens.get(clientId)).filter(t -> clock.instant().plus(SAFETY).isBefore(t.expires())).map(Token::value);
    }

    public void refresh() {
        for (Client c : clients) {
            Token t = tokens.get(c.id());
            if (t == null || !clock.instant().isBefore(t.refreshAt())) {
                try {
                    tokens.put(c.id(), fetch(c.id()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    LOG.warn("no new token for {}: {}", c.id(), e.toString()); // the old one is used until it ends
                }
            }
        }
    }

    private Token fetch(String clientId) throws Exception {
        Instant now = clock.instant();
        String form = Map.of("grant_type", "client_credentials", "client_id", clientId, "scope", "transactions:submit",
                "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer", "client_assertion", assertion(clientId, now)).entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5)).header("content-type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("the identity provider answered " + response.statusCode());
        }
        JsonNode body = json.readTree(response.body());
        long seconds = body.get("expires_in").asLong();
        return new Token(body.get("access_token").asString(), now.plusSeconds(seconds / 2), now.plusSeconds(seconds));
    }

    private String assertion(String clientId, Instant now) throws GeneralSecurityException {
        String text = part(Map.of("alg", "RS256", "typ", "JWT")) + "." + part(Map.of("iss", clientId, "sub", clientId, "aud", endpoint.toString(), "jti", UUID.randomUUID().toString(),
                "iat", now.getEpochSecond(), "exp", now.plusSeconds(60).getEpochSecond()));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key);
        signature.update(text.getBytes(StandardCharsets.US_ASCII));
        return text + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
    }

    private String part(Map<String, Object> content) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(content));
    }
}
