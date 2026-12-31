package com.apiintel.developerstudio;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure OpenAPI contract comparison. Accepts YAML or JSON text (the YAML parser
 * reads JSON too). Reports breaking changes conservatively:
 * removed path/operation/response/schema property, added required request
 * property, and property type changes are breaking; additions are not.
 */
public final class ContractDiff {

    public record Change(String kind, String location, String detail, boolean breaking) {
    }

    public record DiffResult(List<Change> changes, int breakingCount, int nonBreakingCount,
                             String summary) {
    }

    private static final Set<String> METHODS =
            Set.of("get", "post", "put", "patch", "delete", "head", "options", "trace");

    private ContractDiff() {
    }

    public static DiffResult compare(String oldText, String newText) {
        JsonNode oldRoot = parse(oldText, "old");
        JsonNode newRoot = parse(newText, "new");
        List<Change> changes = new ArrayList<>();

        diffPaths(oldRoot.path("paths"), newRoot.path("paths"), changes);
        diffSchemas(oldRoot.path("components").path("schemas"),
                newRoot.path("components").path("schemas"), "components/schemas", changes);

        int breaking = (int) changes.stream().filter(Change::breaking).count();
        int nonBreaking = changes.size() - breaking;
        String summary = changes.isEmpty()
                ? "No contract changes detected."
                : breaking + " breaking, " + nonBreaking + " non-breaking change(s).";
        return new DiffResult(List.copyOf(changes), breaking, nonBreaking, summary);
    }

    private static void diffPaths(JsonNode oldPaths, JsonNode newPaths, List<Change> changes) {
        for (String path : fieldNames(oldPaths)) {
            if (!newPaths.has(path)) {
                changes.add(new Change("REMOVED_PATH", path,
                        "Path " + path + " was removed", true));
                continue;
            }
            JsonNode oldOps = oldPaths.path(path);
            JsonNode newOps = newPaths.path(path);
            for (String method : fieldNames(oldOps)) {
                if (!METHODS.contains(method.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String location = method.toUpperCase(Locale.ROOT) + " " + path;
                if (!newOps.has(method)) {
                    changes.add(new Change("REMOVED_OPERATION", location,
                            "Operation " + location + " was removed", true));
                    continue;
                }
                diffResponses(oldOps.path(method).path("responses"),
                        newOps.path(method).path("responses"), location, changes);
                diffRequestSchema(oldOps.path(method), newOps.path(method), location, changes);
            }
            for (String method : fieldNames(newOps)) {
                if (METHODS.contains(method.toLowerCase(Locale.ROOT)) && !oldOps.has(method)) {
                    String location = method.toUpperCase(Locale.ROOT) + " " + path;
                    changes.add(new Change("ADDED_OPERATION", location,
                            "Operation " + location + " was added", false));
                }
            }
        }
        for (String path : fieldNames(newPaths)) {
            if (!oldPaths.has(path)) {
                changes.add(new Change("ADDED_PATH", path,
                        "Path " + path + " was added", false));
            }
        }
    }

    private static void diffResponses(JsonNode oldResponses, JsonNode newResponses,
                                      String location, List<Change> changes) {
        for (String code : fieldNames(oldResponses)) {
            if (!newResponses.has(code)) {
                changes.add(new Change("REMOVED_RESPONSE", location,
                        "Response " + code + " was removed from " + location, true));
            }
        }
        for (String code : fieldNames(newResponses)) {
            if (!oldResponses.has(code)) {
                changes.add(new Change("ADDED_RESPONSE", location,
                        "Response " + code + " was added to " + location, false));
            }
        }
    }

    /** Inline request-body schemas; $ref schemas are covered by diffSchemas. */
    private static void diffRequestSchema(JsonNode oldOp, JsonNode newOp,
                                          String location, List<Change> changes) {
        JsonNode oldSchema = requestSchema(oldOp);
        JsonNode newSchema = requestSchema(newOp);
        if (oldSchema == null || newSchema == null
                || oldSchema.has("$ref") || newSchema.has("$ref")) {
            return;
        }
        diffProperties(oldSchema, newSchema, location + " request", changes);
    }

    private static JsonNode requestSchema(JsonNode operation) {
        JsonNode content = operation.path("requestBody").path("content");
        Iterator<JsonNode> mediaTypes = content.elements();
        while (mediaTypes.hasNext()) {
            JsonNode schema = mediaTypes.next().path("schema");
            if (!schema.isMissingNode()) {
                return schema;
            }
        }
        return null;
    }

    private static void diffSchemas(JsonNode oldSchemas, JsonNode newSchemas,
                                    String prefix, List<Change> changes) {
        for (String name : fieldNames(oldSchemas)) {
            String location = prefix + "/" + name;
            if (!newSchemas.has(name)) {
                changes.add(new Change("REMOVED_SCHEMA", location,
                        "Schema " + name + " was removed", true));
                continue;
            }
            diffProperties(oldSchemas.path(name), newSchemas.path(name), location, changes);
        }
        for (String name : fieldNames(newSchemas)) {
            if (!oldSchemas.has(name)) {
                changes.add(new Change("ADDED_SCHEMA", prefix + "/" + name,
                        "Schema " + name + " was added", false));
            }
        }
    }

    private static void diffProperties(JsonNode oldSchema, JsonNode newSchema,
                                       String location, List<Change> changes) {
        JsonNode oldProps = oldSchema.path("properties");
        JsonNode newProps = newSchema.path("properties");
        Set<String> oldRequired = stringSet(oldSchema.path("required"));
        Set<String> newRequired = stringSet(newSchema.path("required"));

        for (String prop : fieldNames(oldProps)) {
            String propLocation = location + "." + prop;
            if (!newProps.has(prop)) {
                changes.add(new Change("REMOVED_PROPERTY", propLocation,
                        "Property " + prop + " was removed from " + location, true));
                continue;
            }
            String oldType = typeOf(oldProps.path(prop));
            String newType = typeOf(newProps.path(prop));
            if (!oldType.isEmpty() && !newType.isEmpty() && !oldType.equals(newType)) {
                changes.add(new Change("PROPERTY_TYPE_CHANGED", propLocation,
                        "Property " + prop + " in " + location + " changed type from "
                                + oldType + " to " + newType, true));
            }
            if (!oldRequired.contains(prop) && newRequired.contains(prop)) {
                changes.add(new Change("ADDED_REQUIRED_PROPERTY", propLocation,
                        "Property " + prop + " in " + location + " became required", true));
            }
        }
        for (String prop : fieldNames(newProps)) {
            if (!oldProps.has(prop)) {
                boolean required = newRequired.contains(prop);
                changes.add(new Change(
                        required ? "ADDED_REQUIRED_PROPERTY" : "ADDED_PROPERTY",
                        location + "." + prop,
                        (required ? "Required property " : "Optional property ") + prop
                                + " was added to " + location,
                        required));
            }
        }
    }

    private static String typeOf(JsonNode property) {
        JsonNode type = property.path("type");
        if (type.isTextual()) {
            String format = property.path("format").asText("");
            return format.isEmpty() ? type.asText() : type.asText() + "/" + format;
        }
        if (type.isArray() && !type.isEmpty()) {
            return type.get(0).asText("");
        }
        return property.path("$ref").asText("");
    }

    private static JsonNode parse(String text, String label) {
        if (text == null || text.isBlank()) {
            return new YAMLMapper().createObjectNode();
        }
        try {
            JsonNode node = new YAMLMapper().readTree(text);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(label + " contract must be a YAML/JSON object");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    label + " contract is not valid YAML/JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        if (node != null && node.isObject()) {
            Iterator<String> it = node.fieldNames();
            while (it.hasNext()) {
                names.add(it.next());
            }
        }
        return names;
    }

    private static Set<String> stringSet(JsonNode array) {
        Set<String> values = new LinkedHashSet<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                values.add(item.asText());
            }
        }
        return values;
    }
}
