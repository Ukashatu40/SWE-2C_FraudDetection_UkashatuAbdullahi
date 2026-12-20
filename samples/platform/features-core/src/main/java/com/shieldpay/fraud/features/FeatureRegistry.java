package com.shieldpay.fraud.features;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The registered streams and features of configs/features/windows.yaml. */
public final class FeatureRegistry {

    /** The columns of a window entry, in the order of {@link WindowEntry#encode()}. */
    public enum Column {
        ID("transaction.id"), AMOUNT("transaction.amount_inr"), MERCHANT("transaction.merchant_id"),
        COUNTRY("transaction.merchant_country"), CARD("transaction.card");

        final String field;

        Column(String field) {
            this.field = field;
        }

        static Column ofField(String field) {
            for (Column c : values()) {
                if (c.field.equals(field)) {
                    return c;
                }
            }
            throw new IllegalArgumentException("windows do not keep the field " + field);
        }
    }

    public record Stream(String id, String scope, Duration retention, int cap, Set<String> channels, Set<String> mccs, Long maxAmountMinor) {

        /** The entity this transaction belongs to in this stream, or empty when it has none. */
        public Optional<String> entity(EnrichedTransaction tx) {
            String value = switch (scope) {
                case "cardholder" -> tx.getCore().getCardNumberHash();
                case "device" -> tx.getCore().getDeviceFingerprintHash();
                case "network" -> tx.getIp().getIpHash();
                case "merchant" -> tx.getCore().getMerchant().getMerchantId();
                case "terminal" -> tx.getCore().getMerchant().getTerminalId();
                default -> throw new IllegalStateException("unknown scope " + scope);
            };
            return value.isEmpty() ? Optional.empty() : Optional.of(value);
        }

        /** Whether the transaction belongs in this stream. An unknown amount never passes an amount filter. */
        public boolean accepts(EnrichedTransaction tx) {
            return (channels.isEmpty() || channels.contains(WindowEntry.channelName(tx.getCore().getChannel())))
                    && (mccs.isEmpty() || mccs.contains(tx.getCore().getMerchant().getMcc()))
                    && (maxAmountMinor == null || tx.hasBaseAmount() && tx.getBaseAmount().getAmountMinor() <= maxAmountMinor);
        }

        /** The braces keep all streams of one entity in one Redis Cluster slot. */
        public String key(String entity) {
            return "fs:w:{" + scope + ":" + entity + "}:" + id;
        }
    }

    public record Feature(String name, String stream, Aggregate aggregate, Column column, Duration window) {}

    private static final Map<String, String> DEFAULT_STREAM =
            Map.of("cardholder", "card_all", "device", "device_all", "network", "network_all", "terminal", "terminal_all");

    private final Map<String, Stream> streams = new LinkedHashMap<>();
    private final Map<String, Feature> features = new LinkedHashMap<>();
    private final Set<String> batch;

    private FeatureRegistry(JsonNode root) {
        for (JsonNode s : root.get("streams")) {
            JsonNode filter = s.path("filter");
            JsonNode max = filter.path("max_amount_inr");
            Stream stream = new Stream(s.get("id").asString(), s.get("scope").asString(), duration(s.get("retention").asString()),
                    s.get("cap").asInt(), texts(filter.path("channel")), texts(filter.path("mcc")), max.isMissingNode() ? null : max.asLong() * 100);
            streams.put(stream.id(), stream);
        }
        for (JsonNode f : root.get("features")) {
            Feature feature = new Feature(f.get("name").asString(), f.get("stream").asString(), Aggregate.valueOf(f.get("aggregate").asString().toUpperCase()),
                    Column.ofField(f.get("of").asString()), duration(f.get("duration").asString()));
            if (!streams.containsKey(feature.stream())) {
                throw new IllegalArgumentException("feature " + feature.name() + " uses unknown stream " + feature.stream());
            }
            features.put(feature.name(), feature);
        }
        batch = StreamSupport.stream(root.get("batch").spliterator(), false).map(b -> b.get("name").asString()).collect(Collectors.toUnmodifiableSet());
    }

    public static FeatureRegistry load(Path file) {
        try (var in = Files.newInputStream(file)) {
            return new FeatureRegistry(new YAMLMapper().readTree(in));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public java.util.Collection<Stream> streams() {
        return streams.values();
    }

    public java.util.Collection<Feature> features() {
        return features.values();
    }

    public Set<String> batchFeatures() {
        return batch;
    }

    public Stream stream(String id) {
        return streams.get(id);
    }

    public Optional<Feature> feature(String name) {
        return Optional.ofNullable(features.get(name));
    }

    /** The registered feature that answers a window in a rule, if there is one. */
    public Optional<Feature> find(String scope, String streamId, String aggregate, boolean distinct, String field, Duration window) {
        String stream = streamId != null ? streamId : DEFAULT_STREAM.get(scope);
        Aggregate wanted = distinct ? Aggregate.COUNT_DISTINCT : Aggregate.valueOf(aggregate.toUpperCase());
        return features.values().stream()
                .filter(f -> f.stream().equals(stream) && f.aggregate() == wanted && f.column().field.equals(field) && f.window().equals(window))
                .findFirst();
    }

    public static Duration duration(String text) {
        long n = Long.parseLong(text.substring(0, text.length() - 1));
        return switch (text.charAt(text.length() - 1)) {
            case 's' -> Duration.ofSeconds(n);
            case 'm' -> Duration.ofMinutes(n);
            case 'h' -> Duration.ofHours(n);
            case 'd' -> Duration.ofDays(n);
            default -> throw new IllegalArgumentException("not a duration: " + text);
        };
    }

    private static Set<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).collect(Collectors.toUnmodifiableSet());
    }
}
