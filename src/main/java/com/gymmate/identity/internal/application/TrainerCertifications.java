package com.gymmate.identity.internal.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a trainer's certifications for display and writes them as a list of names. The column is free-form JSONB (default
 * {@code []}) with no fixed shape, so this accepts an array whose entries are strings, or
 * objects with a string {@code name}, and skips every other entry. Anything that is not a JSON
 * array (null, blank, malformed, an object) reads as no certifications. Names are trimmed and
 * blank names skipped.
 */
final class TrainerCertifications {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private TrainerCertifications() {
    }

    static String toJson(List<String> names) {
        return JSON.writeValueAsString(names);
    }

    static List<String> displayNames(String certificationsJson) {
        if (certificationsJson == null || certificationsJson.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = JSON.readTree(certificationsJson);
        } catch (JacksonException e) {
            return List.of();
        }
        if (root == null || !root.isArray()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode entry : root) {
            JsonNode name = entry.isObject() ? entry.get("name") : entry;
            if (name != null && name.isString()) {
                String trimmed = name.asString().strip();
                if (!trimmed.isEmpty()) {
                    names.add(trimmed);
                }
            }
        }
        return List.copyOf(names);
    }
}
