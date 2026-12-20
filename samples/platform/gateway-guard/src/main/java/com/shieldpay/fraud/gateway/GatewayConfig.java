package com.shieldpay.fraud.gateway;

import com.shieldpay.fraud.gateway.application.Clients;
import com.shieldpay.fraud.gateway.application.Contracts;
import com.shieldpay.fraud.gateway.application.Contracts.Adaptive;
import com.shieldpay.fraud.gateway.application.Contracts.Endpoint;
import com.shieldpay.fraud.gateway.application.Contracts.Rate;
import com.shieldpay.fraud.gateway.application.Route;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads the files that also generate the configuration of Envoy and the API documentation. Nothing here has a default. */
record GatewayConfig(List<Route> routes, Map<String, String> operations, Contracts contracts, Duration storeTimeout, Duration answerAge, int pods) {

    private static final String ID = "[A-Za-z0-9_-]{1,64}";

    static GatewayConfig load(Path configs) {
        JsonNode file = read(configs.resolve("gateway/routes.yaml"));
        List<Route> routes = new ArrayList<>();
        Map<String, String> operations = new HashMap<>();
        Duration age = Duration.ZERO;
        for (JsonNode r : file.get("routes")) {
            String path = r.get("path").asString();
            boolean body = r.path("transform").has("body");
            routes.add(route(r, path.replaceAll("\\{\\w+}", ID), body));
            if (body) {
                operations.put(r.get("id").asString(), r.get("method").asString() + " " + path);
            }
            if (r.get("cache_ttl_s").asInt() > 0) {
                age = Duration.ofSeconds(r.get("cache_ttl_s").asInt());
            }
        }
        for (JsonNode r : file.get("http_routes")) {
            routes.add(route(r, r.get("prefix").asString() + "[A-Za-z0-9/_.-]*", false));
        }
        JsonNode limits = read(configs.resolve("gateway/rate-limits.yaml"));
        int pods = read(configs.resolve("security/mesh.yaml")).at("/services/api-gateway/replicas").asInt();
        Contracts contracts = contracts(limits);
        routes.forEach(r -> {
            if (!contracts.endpoints().containsKey(r.id())) {
                throw new IllegalArgumentException("no limit for " + r.id());
            }
        });
        return new GatewayConfig(List.copyOf(routes), operations, contracts, Duration.ofMillis(limits.at("/store/timeout_ms").asInt()), age, pods);
    }

    private static Route route(JsonNode r, String path, boolean body) {
        JsonNode auth = r.get("auth");
        JsonNode extra = auth.path("extra_scope_when");
        Optional<Route.ExtraScope> extraScope = extra.isMissingNode() ? Optional.empty() : Optional.of(new Route.ExtraScope(spellings(extra.get("query").asString().split("=")[0]), extra.get("scope").asString()));
        return new Route(r.get("id").asString(), r.get("method").asString(), Pattern.compile(path), texts(auth.get("schemes")), texts(auth.get("scopes")), extraScope, body);
    }

    /** The transcoder takes a parameter in snake case and in camel case. */
    private static Set<String> spellings(String snake) {
        return Set.of(snake, Pattern.compile("_(\\w)").matcher(snake).replaceAll(m -> m.group(1).toUpperCase()));
    }

    private static Contracts contracts(JsonNode f) {
        Map<String, Map<String, Rate>> contracts = new HashMap<>();
        f.get("contracts").forEachEntry((name, c) -> {
            Map<String, Rate> rates = new HashMap<>();
            c.forEachEntry((kind, rate) -> rates.put(kind, Rate.parse(rate.asString())));
            contracts.put(name, rates);
        });
        Map<String, Endpoint> endpoints = new HashMap<>();
        f.get("endpoints").forEachEntry((id, e) -> endpoints.put(id, new Endpoint(e.get("kind").asString(), Rate.parse(e.get("all_clients").asString()),
                e.has("per_person") ? Optional.of(Rate.parse(e.get("per_person").asString())) : Optional.empty())));
        JsonNode a = f.get("adaptive");
        String fallback = f.get("default_contract").asString();
        if (!contracts.containsKey(fallback)) {
            throw new IllegalArgumentException("the default contract does not exist: " + fallback);
        }
        return new Contracts(contracts, fallback, Rate.parse(f.at("/anonymous/per_ip").asString()), f.at("/anonymous/ipv6_prefix").asInt(), endpoints, Rate.parse(f.get("global").asString()),
                new Adaptive(a.get("applies_to").asString(), a.get("factor").asDouble(), a.get("alert").asString(), Duration.ofSeconds(a.get("expires_after_s").asLong())));
    }

    static Clients clients(Path file, Contracts contracts) {
        List<Clients.Client> clients = new ArrayList<>();
        for (JsonNode c : read(file).get("clients")) {
            if (!contracts.contracts().containsKey(c.get("contract").asString())) {
                throw new IllegalArgumentException("client " + c.get("id").asString() + " has an unknown contract");
            }
            JsonNode k = c.path("api_key");
            clients.add(new Clients.Client(c.get("id").asString(), c.get("contract").asString(), texts(c.path("markets")), k.isMissingNode() ? Optional.empty()
                    : Optional.of(new Clients.ApiKey(k.get("sha256").asString(), List.copyOf(texts(k.get("networks"))), LocalDate.parse(k.get("expires").asString())))));
        }
        return new Clients(clients);
    }

    private static Set<String> texts(JsonNode list) {
        return StreamSupport.stream(list.spliterator(), false).map(JsonNode::asString).collect(Collectors.toUnmodifiableSet());
    }

    private static JsonNode read(Path file) {
        try {
            return new YAMLMapper().readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
