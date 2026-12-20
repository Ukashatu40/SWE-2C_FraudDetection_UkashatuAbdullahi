package com.shieldpay.fraud.gateway.adapter.out.schema;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import com.shieldpay.fraud.gateway.application.RequestSchemas;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Checks request bodies against api-specs/openapi [PDF p.14]. Stricter than the document in one point: a field that the
 * contract does not know is refused. A client that sends a CVV has to learn that at once, and not find it ignored.
 */
public final class OpenApiSchemas implements RequestSchemas {

    private static final int MOST_PROBLEMS = 5;
    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z_]{1,40}");

    private final JsonMapper json = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final Map<String, Schema> byRoute = new HashMap<>();

    /** {@code operations}: route id to "METHOD path". */
    public OpenApiSchemas(Path openApi, Map<String, String> operations) {
        JsonNode root;
        try {
            root = new YAMLMapper().readTree(Files.readString(openApi));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        root.at("/components/schemas").forEach(s -> {
            if (s.has("properties") && s.has("x-proto-message")) {
                ((ObjectNode) s).put("additionalProperties", false);
            }
        });
        SchemaRegistry registry = SchemaRegistry.withDialect(Dialects.getOpenApi30());
        operations.forEach((route, operation) -> {
            String[] parts = operation.split(" ");
            JsonNode body = root.path("paths").path(parts[1]).path(parts[0].toLowerCase()).at("/requestBody/content/application~1json/schema");
            if (body.isMissingNode()) {
                throw new IllegalArgumentException("no request schema for " + operation);
            }
            ObjectNode document = json.createObjectNode();
            document.set("$ref", body.get("$ref"));
            document.set("components", root.get("components"));
            Schema schema = registry.getSchema(document);
            schema.initializeValidators();
            byRoute.put(route, schema);
        });
    }

    @Override
    public Body check(String route, byte[] body) {
        JsonNode node;
        try {
            node = json.readTree(body);
        } catch (JacksonException e) {
            return new Body(List.of("the body is not valid JSON"), false);
        }
        if (!node.isObject()) {
            return new Body(List.of("the body must be a JSON object"), false);
        }
        return new Body(byRoute.get(route).validate(node).stream().map(OpenApiSchemas::problem).distinct().limit(MOST_PROBLEMS).toList(), !node.path("pan").isMissingNode());
    }

    /** The message of the library repeats the value, which can be a card number. This one does not. */
    private static String problem(Error e) {
        String place = e.getInstanceLocation().toString();
        String name = e.getProperty() != null && FIELD_NAME.matcher(e.getProperty()).matches() ? " " + e.getProperty() : "";
        return (place.isEmpty() ? "body" : place) + ": " + switch (e.getKeyword()) {
            case "required" -> "missing" + name;
            case "additionalProperties" -> "unknown field" + name;
            case "type" -> "wrong type";
            case "enum" -> "not one of the allowed values";
            case "oneOf" -> "needs exactly one of the alternatives";
            case null -> "not valid";
            default -> "breaks the rule " + e.getKeyword();
        };
    }
}
