package com.wowcompanion.shared.application;

import java.util.ArrayList;
import java.util.List;

import com.wowcompanion.shared.domain.ProviderSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class ProviderSourceMetadata {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ProviderSourceMetadata() {}

    public static String toJson(List<ProviderSource> sources) {
        try {
            return OBJECT_MAPPER.writeValueAsString(sources);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Provider source metadata could not be encoded.");
        }
    }

    public static String stringsToJson(List<String> values) {
        try {
            return OBJECT_MAPPER.writeValueAsString(values);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Provider requirements could not be encoded.");
        }
    }

    public static List<ProviderSource> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode values = OBJECT_MAPPER.readTree(json);
            if (values == null || !values.isArray()) {
                throw new IllegalArgumentException("Provider source metadata is invalid.");
            }
            List<ProviderSource> sources = new ArrayList<>();
            for (JsonNode value : values) {
                sources.add(new ProviderSource(
                        requiredText(value, "key"),
                        requiredText(value, "licence"),
                        requiredText(value, "label"),
                        requiredText(value, "url")));
            }
            return List.copyOf(sources);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Provider source metadata could not be decoded.");
        }
    }

    public static List<String> stringsFromJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode values = OBJECT_MAPPER.readTree(json);
            if (values == null || !values.isArray()) {
                throw new IllegalArgumentException("Provider requirements are invalid.");
            }
            List<String> result = new ArrayList<>();
            for (JsonNode value : values) {
                if (!value.isString() || value.stringValue().isBlank()) {
                    throw new IllegalArgumentException("Provider requirements are invalid.");
                }
                result.add(value.stringValue());
            }
            return List.copyOf(result);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Provider requirements could not be decoded.");
        }
    }

    private static String requiredText(JsonNode value, String field) {
        JsonNode node = value == null ? null : value.get(field);
        if (node == null || !node.isString() || node.stringValue().isBlank()) {
            throw new IllegalArgumentException("Provider source metadata is invalid.");
        }
        return node.stringValue();
    }
}
