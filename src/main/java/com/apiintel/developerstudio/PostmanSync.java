package com.apiintel.developerstudio;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure Postman collection merge.
 *
 * <p>Generated items are merged into the existing collection by request/folder
 * name (recursively for folders). Existing collection-level {@code info},
 * {@code auth}, {@code event}, and {@code variable} are preserved untouched,
 * and existing items that are not in the generated collection are never
 * deleted — they are counted as preserved.</p>
 */
public final class PostmanSync {

    public record MergeResult(String collectionJson, int added, int updated, int preserved,
                              List<String> addedNames, List<String> updatedNames) {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PostmanSync() {
    }

    public static MergeResult merge(String existingJson, String generatedJson) {
        ObjectNode generated = parse(generatedJson, "generated");
        if (existingJson == null || existingJson.isBlank()) {
            Counts counts = new Counts();
            countAll(generated.path("item"), counts);
            return new MergeResult(write(generated), counts.added, 0, 0,
                    List.copyOf(counts.addedNames), List.of());
        }
        ObjectNode existing = parse(existingJson, "existing");
        if (generatedJson == null || generatedJson.isBlank()) {
            Counts counts = new Counts();
            counts.preserved = countItems(existing.path("item"));
            return new MergeResult(write(existing), 0, 0, counts.preserved, List.of(), List.of());
        }

        // Work on a copy so the caller's parsed tree is never mutated, and so
        // info/auth/event/variable from the existing collection survive as-is.
        ObjectNode merged = existing.deepCopy();
        if (!merged.has("item") || !merged.path("item").isArray()) {
            merged.set("item", MAPPER.createArrayNode());
        }
        Counts counts = new Counts();
        mergeItems((ArrayNode) merged.path("item"), generated.path("item"), counts);
        return new MergeResult(write(merged), counts.added, counts.updated, counts.preserved,
                List.copyOf(counts.addedNames), List.copyOf(counts.updatedNames));
    }

    private static void mergeItems(ArrayNode existingItems, JsonNode generatedItems, Counts counts) {
        if (generatedItems == null || !generatedItems.isArray()) {
            counts.preserved += existingItems.size();
            return;
        }
        boolean[] matched = new boolean[existingItems.size()];
        for (JsonNode generatedItem : generatedItems) {
            String name = generatedItem.path("name").asText("");
            int index = indexOfName(existingItems, name);
            if (index < 0) {
                existingItems.add(generatedItem.deepCopy());
                counts.added++;
                counts.addedNames.add(name);
                continue;
            }
            if (index < matched.length) {
                matched[index] = true;
            }
            JsonNode existingItem = existingItems.get(index);
            boolean existingIsFolder = existingItem.path("item").isArray();
            boolean generatedIsFolder = generatedItem.path("item").isArray();
            if (existingIsFolder && generatedIsFolder) {
                // Recurse into the folder, preserving its own metadata.
                mergeItems((ArrayNode) existingItem.path("item"), generatedItem.path("item"), counts);
            } else {
                existingItems.set(index, generatedItem.deepCopy());
                counts.updated++;
                counts.updatedNames.add(name);
            }
        }
        for (boolean wasMatched : matched) {
            if (!wasMatched) {
                counts.preserved++;
            }
        }
    }

    private static int indexOfName(ArrayNode items, String name) {
        for (int i = 0; i < items.size(); i++) {
            if (name.equals(items.get(i).path("name").asText(""))) {
                return i;
            }
        }
        return -1;
    }

    private static void countAll(JsonNode items, Counts counts) {
        if (items == null || !items.isArray()) {
            return;
        }
        for (JsonNode item : items) {
            counts.added++;
            counts.addedNames.add(item.path("name").asText(""));
            countAll(item.path("item"), counts);
        }
    }

    private static int countItems(JsonNode items) {
        if (items == null || !items.isArray()) {
            return 0;
        }
        int total = 0;
        for (JsonNode item : items) {
            total += 1 + countItems(item.path("item"));
        }
        return total;
    }

    private static ObjectNode parse(String json, String label) {
        if (json == null || json.isBlank()) {
            return MAPPER.createObjectNode();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(label + " Postman collection must be a JSON object");
            }
            return (ObjectNode) node;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    label + " Postman collection is not valid JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static String write(ObjectNode node) {
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise merged Postman collection", e);
        }
    }

    private static final class Counts {
        private int added;
        private int updated;
        private int preserved;
        private final List<String> addedNames = new ArrayList<>();
        private final List<String> updatedNames = new ArrayList<>();
    }
}
