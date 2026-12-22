package com.shieldpay.fraud.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.gateway.adapter.out.schema.OpenApiSchemas;
import com.shieldpay.fraud.gateway.application.AdmitRequest;
import com.shieldpay.fraud.gateway.application.Authenticator;
import com.shieldpay.fraud.gateway.application.Caller;
import com.shieldpay.fraud.gateway.application.Clients;
import com.shieldpay.fraud.gateway.application.Clients.ApiKey;
import com.shieldpay.fraud.gateway.application.Clients.Client;
import com.shieldpay.fraud.gateway.application.Inbound;
import com.shieldpay.fraud.gateway.application.LocalLimiter;
import com.shieldpay.fraud.gateway.application.Observer;
import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import com.shieldpay.fraud.gateway.application.Refusal;
import com.shieldpay.fraud.gateway.application.Verdict;
import com.shieldpay.fraud.gateway.application.Verdict.Allowed;
import com.shieldpay.fraud.gateway.application.Verdict.Refused;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The decision about a request, with the real routes, limits and schemas and without a server. */
class AdmitRequestTest {

    private static final Path REPO = Path.of(System.getProperty("repo.root"));
    private static final GatewayConfig CONFIG = GatewayConfig.load(REPO.resolve("configs"));
    private static final OpenApiSchemas SCHEMAS = new OpenApiSchemas(REPO.resolve("api-specs/openapi/fraud-api.v1.yaml"), CONFIG.operations());
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final String KEY = "k-0123456789";
    private static final String PAN = "4000000000000002";
    private static final String PAYMENT = """
            {"channelReference":"r-1","%s":"%s","amount":{"amountMinor":"1000","currency":"INR"},"channel":"CHANNEL_ECOMMERCE",
             "merchant":{"merchantId":"m-1","mcc":"5411","country":"IN"},"transactionTime":"2026-12-20T10:00:00Z","market":"IN"}""";

    private final List<String> events = new ArrayList<>();
    private final List<String> answered = new ArrayList<>();
    private final Clients clients = new Clients(List.of(new Client("large", "large-acquirer", Set.of(), Optional.empty()), new Client("issuer", "issuer-core", Set.of(), Optional.empty()),
            new Client("old", "legacy", Set.of("IN"), Optional.of(new ApiKey(Clients.sha256(KEY), List.of("198.51.100.0/24"), LocalDate.parse("2026-12-31"))))));
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AdmitRequest admit = admit(clock);

    private AdmitRequest admit(Clock clock) {
        return new AdmitRequest(CONFIG.routes(), new Authenticator(clients, clock), clients, CONFIG.contracts(), new LocalLimiter(1, clock), SCHEMAS, id -> Optional.of("token-of-" + id), new Observer() {
            @Override
            public void finished(String route, String outcome, long nanos) {}

            @Override
            public void answered(Caller caller, String route, String outcome) {
                answered.add(caller.account() + " " + route + " " + outcome);
            }

            @Override
            public void refused(String route, Refusal reason, Optional<Caller> caller, Optional<Tier> tier, String address, String correlationId) {
                events.add(route + " " + reason + " " + caller.map(Caller::account).orElse("-") + " " + tier.map(Tier::name).orElse("-"));
            }

            @Override
            public void tightened(String clientId, double factor, boolean active) {}

            @Override
            public void countedLocally() {}

            @Override
            public void cache(boolean hit) {}
        });
    }

    private static Map<String, Object> machine(String id, String scope) {
        return Map.of("sub", id, "client_id", id, "scope", scope, "markets", "IN");
    }

    private static Map<String, Object> person(String scope) {
        return Map.of("sub", "p-1", "roles", List.of("some-role"), "scope", scope, "markets", "IN");
    }

    private static Map<String, Object> bound(Map<String, Object> claims, String print) {
        Map<String, Object> all = new java.util.HashMap<>(claims);
        all.put("cnf", Map.of("x5t#S256", print));
        return all;
    }

    private static Inbound post(String body, Map<String, Object> claims, String certificate) {
        return new Inbound("POST", "/api/v1/transactions", "", "203.0.113.7", "c-1", true, claims, Optional.empty(), Optional.ofNullable(certificate), body.getBytes(StandardCharsets.UTF_8));
    }

    private static Inbound get(String path, String query, Map<String, Object> claims) {
        return new Inbound("GET", path, query, "203.0.113.7", "c-1", true, claims, Optional.empty(), Optional.empty(), new byte[0]);
    }

    private static Inbound withKey(String key, String address) {
        return new Inbound("POST", "/api/v1/transactions", "", address, "c-1", false, Map.of(), Optional.of(key), Optional.empty(), PAYMENT.formatted("networkToken", "t").getBytes(StandardCharsets.UTF_8));
    }

    private static Refusal reason(Verdict v) {
        return v instanceof Refused r ? r.reason() : null;
    }

    @Test
    void aPaymentWithATokenIsAllowed() {
        Verdict v = admit.admit(post(PAYMENT.formatted("networkToken", "t"), machine("large", "transactions:submit risk:read"), null));
        assertThat(v).isInstanceOf(Allowed.class);
        assertThat(v.quota().orElseThrow().limit()).isEqualTo(1000);
        assertThat(v.quota().orElseThrow().remaining()).isEqualTo(999);
    }

    @ParameterizedTest
    @CsvSource({"true, true, true, ", "false, true, true, NOT_ALLOWED", "true, false, true, NOT_ALLOWED", "true, true, false, UNAUTHENTICATED"})
    void aCardNumberNeedsScopeBoundTokenAndCertificate(boolean scope, boolean boundToken, boolean rightCertificate, Refusal expected) {
        Map<String, Object> claims = machine("large", scope ? "transactions:submit cards:pan" : "transactions:submit");
        Verdict v = admit.admit(post(PAYMENT.formatted("pan", PAN), boundToken ? bound(claims, "print") : claims, rightCertificate ? "print" : "other"));
        assertThat(reason(v)).isEqualTo(expected);
    }

    @Test
    void aTokenBoundToACertificateIsWorthNothingWithoutIt() {
        Map<String, Object> claims = bound(machine("large", "transactions:submit"), "print");
        assertThat(reason(admit.admit(post(PAYMENT.formatted("networkToken", "t"), claims, null)))).isEqualTo(Refusal.UNAUTHENTICATED);
    }

    @Test
    void anApiKeyWorksFromItsNetworkUntilItEndsAndIsReplacedByAToken() {
        assertThat(((Allowed) admit.admit(withKey(KEY, "198.51.100.9"))).token()).contains("token-of-old");
        assertThat(reason(admit.admit(withKey(KEY, "198.51.101.9")))).isEqualTo(Refusal.UNAUTHENTICATED);
        assertThat(reason(admit.admit(withKey("wrong", "198.51.100.9")))).isEqualTo(Refusal.UNAUTHENTICATED);
        assertThat(reason(admit(Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC)).admit(withKey(KEY, "198.51.100.9")))).isEqualTo(Refusal.UNAUTHENTICATED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"include_explanation=true", "includeExplanation=true", "includeExplanation=1", "include%5Fexplanation=true", "x=1&includeExplanation", "includeExplanation=false&include_explanation=TRUE"})
    void theExplanationNeedsItsScopeInEverySpelling(String query) {
        String path = "/api/v1/transactions/t-1/risk-score";
        assertThat(reason(admit.admit(get(path, query, machine("issuer", "risk:read"))))).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(admit.admit(get(path, query, machine("issuer", "risk:read risk:explain")))).isInstanceOf(Allowed.class);
        assertThat(admit.admit(get(path, "includeExplanation=false", machine("issuer", "risk:read")))).isInstanceOf(Allowed.class);
        assertThat(answered).as("who reads what").endsWith("issuer get-risk-score ALLOWED").contains("issuer get-risk-score NOT_ALLOWED");
    }

    @Test
    void eachRouteTakesOnlyItsKindOfCredentialsAndScope() {
        assertThat(admit.admit(get("/api/v1/cases", "", person("cases:read")))).isInstanceOf(Allowed.class);
        assertThat(reason(admit.admit(get("/api/v1/cases", "", person("rules:read"))))).isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(reason(admit.admit(get("/api/v1/cases", "", machine("large", "cases:read"))))).as("a machine in a route for people").isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(reason(admit.admit(get("/audit/v1/entries", "", person("audit:read"))))).isNull();
        assertThat(reason(admit.admit(get("/api/v1/unknown", "", person("cases:read"))))).isEqualTo(Refusal.NOT_FOUND);
        assertThat(reason(admit.admit(get("/api/v1/cases/../rules", "", person("cases:read"))))).isEqualTo(Refusal.NOT_FOUND);
    }

    @Test
    void theContractDecidesWhatAClientMayUse() {
        assertThat(reason(admit.admit(post(PAYMENT.formatted("networkToken", "t"), machine("issuer", "transactions:submit"), null)))).as("no payments in this contract").isEqualTo(Refusal.NOT_ALLOWED);
        assertThat(admit.admit(post(PAYMENT.formatted("networkToken", "t"), machine("not-registered-yet", "transactions:submit"), null)).quota().orElseThrow().limit()).as("smallest contract").isEqualTo(100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-an-address", "203.0.113.7:443"})
    void aRequestWithoutAReadableAddressIsRefusedNotAnError(String address) {
        Inbound none = new Inbound("GET", "/api/v1/cases", "", address, "c-1", false, Map.of(), Optional.empty(), Optional.empty(), new byte[0]);
        assertThat(reason(admit.admit(none))).isEqualTo(Refusal.UNAUTHENTICATED);
        assertThat(reason(admit.admit(withKey(KEY, address)))).as("a key bound to a network").isEqualTo(Refusal.UNAUTHENTICATED);
    }

    @Test
    void guessingIsStoppedAtFiftyPerMinuteAndValidCallersAreNotCounted() {
        Inbound good = post(PAYMENT.formatted("networkToken", "t"), machine("large", "transactions:submit"), null);
        for (int i = 0; i < 50; i++) {
            assertThat(reason(admit.admit(get("/api/v1/cases", "", Map.of())))).isEqualTo(Refusal.UNAUTHENTICATED);
            assertThat(admit.admit(good)).isInstanceOf(Allowed.class);
        }
        Refused stopped = (Refused) admit.admit(get("/api/v1/cases", "", Map.of()));
        assertThat(stopped.reason()).isEqualTo(Refusal.TOO_MANY);
        assertThat(stopped.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(admit.admit(good)).as("a good client behind the same address").isInstanceOf(Allowed.class);
        assertThat(events.getLast()).isEqualTo("list-cases TOO_MANY - ADDRESS");
    }

    @Test
    void refusedAndWrongRequestsOfAClientCountToo() {
        for (int i = 0; i < 100; i++) {
            assertThat(reason(admit.admit(post("{}", machine("new", "transactions:submit"), null)))).isEqualTo(Refusal.INVALID);
        }
        assertThat(reason(admit.admit(post("{}", machine("new", "transactions:submit"), null)))).isEqualTo(Refusal.TOO_MANY);
    }

    @Test
    void aWrongBodyIsExplainedWithoutItsValues() {
        String body = PAYMENT.formatted("networkToken", "t").replace("\"IN\"}", "\"IN\",\"cvv\":\"123\",\"" + PAN + "\":\"x\"}").replace("CHANNEL_ECOMMERCE", PAN).replace("\"currency\":\"INR\"", "\"currency\":\"INR\",\"note\":\"" + PAN + "\"");
        Refused r = (Refused) admit.admit(post(body, machine("large", "transactions:submit"), null));
        assertThat(r.reason()).isEqualTo(Refusal.INVALID);
        assertThat(r.message()).contains("unknown field cvv", "/channel: not one of the allowed values", "/amount: unknown field note").doesNotContain(PAN).doesNotContain("123");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"pan\":\"1\",\"pan\":\"2\"}", "null", "{\"network_token\":\"t\"}"})
    void aBrokenBodyIsRefused(String body) {
        assertThat(reason(admit.admit(post(body, bound(machine("large", "transactions:submit cards:pan"), "print"), "print")))).isEqualTo(Refusal.INVALID);
    }

    @Test
    void theExamplesOfTheDocumentationAreAccepted() {
        assertThat(CONFIG.operations()).containsOnlyKeys("submit-transaction", "decide-case", "create-rule");
        CONFIG.operations().forEach((route, operation) -> {
            var doc = new tools.jackson.dataformat.yaml.YAMLMapper().readTree(REPO.resolve("api-specs/openapi/fraud-api.v1.yaml").toFile());
            String[] parts = operation.split(" ");
            doc.path("paths").path(parts[1]).path(parts[0].toLowerCase()).at("/requestBody/content/application~1json/examples").forEach(e ->
                    assertThat(SCHEMAS.check(route, e.get("value").toString().getBytes(StandardCharsets.UTF_8)).problems()).as(route).isEmpty());
        });
    }
}
