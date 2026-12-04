package com.wowcompanion.synchronization.provider.foreverdb;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.wowcompanion.shared.domain.ProviderSource;
import tools.jackson.databind.JsonNode;

public final class ForeverDbRightsPolicy {
    private static final Set<String> REUSABLE_LICENSES = Set.of(
            "GPL-3.0",
            "GPL-3.0-ONLY",
            "GPL-3.0-OR-LATER",
            "MIT",
            "CC-BY-SA-4.0");

    public Assessment assess(JsonNode record) {
        JsonNode sourcesNode = record == null ? null : record.get("sources");
        if (sourcesNode == null || !sourcesNode.isArray() || sourcesNode.isEmpty()) {
            return new Assessment(false, "SOURCE_EVIDENCE_MISSING", List.of());
        }

        List<ForeverDbSource> sources = new ArrayList<>();
        for (JsonNode source : sourcesNode) {
            ForeverDbSource parsed = parseSource(source);
            if (parsed == null) {
                return new Assessment(false, "SOURCE_EVIDENCE_INVALID", List.of());
            }
            sources.add(parsed);
        }
        List<ProviderSource> metadata = sources.stream()
                .map(source -> new ProviderSource(
                        source.key(), source.licence(), source.label(), source.url()))
                .toList();
        if (!reusableSources(metadata)) {
            return new Assessment(false, "SOURCE_LICENSE_UNRESOLVED", List.of());
        }
        return new Assessment(true, null, List.copyOf(sources));
    }

    public static boolean reusableSources(List<ProviderSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return false;
        }
        for (ProviderSource source : sources) {
            if (source == null || blank(source.key()) || blank(source.licence())
                    || blank(source.label()) || blank(source.url())
                    || !REUSABLE_LICENSES.contains(normalizeLicense(source.licence()))
                    || "vmangos".equalsIgnoreCase(source.key())) {
                return false;
            }
            try {
                URI uri = URI.create(source.url());
                if (!("http".equalsIgnoreCase(uri.getScheme())
                        || "https".equalsIgnoreCase(uri.getScheme()))
                        || uri.getHost() == null || uri.getUserInfo() != null) {
                    return false;
                }
            } catch (IllegalArgumentException exception) {
                return false;
            }
        }
        return true;
    }

    public static String sourceClassification(
            JsonNode record, List<ForeverDbSource> sources) {
        JsonNode seen = record == null ? null : record.get("seenInForever");
        if (seen != null && seen.isBoolean() && seen.booleanValue()) {
            return "FOREVER_VERIFIED";
        }
        if (sources.stream().anyMatch(source -> source.key().equalsIgnoreCase("cmangos")
                || source.key().equalsIgnoreCase("classic"))) {
            return "CLASSIC_FALLBACK";
        }
        return "PROVIDER_REPORTED";
    }

    private static ForeverDbSource parseSource(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String key = text(node.get("key"));
        String licence = text(node.get("licence"));
        String label = text(node.get("label"));
        String url = text(node.get("url"));
        if (key == null || licence == null || label == null || url == null) {
            return null;
        }
        try {
            URI uri = URI.create(url);
            if (!("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null) {
                return null;
            }
        } catch (IllegalArgumentException exception) {
            return null;
        }
        return new ForeverDbSource(key, licence, label, url);
    }

    private static String normalizeLicense(String licence) {
        String normalized = licence.toUpperCase(Locale.ROOT)
                .replace(" ", "")
                .replace("_", "-");
        if ("GPLV3".equals(normalized) || "GPL-3".equals(normalized)) {
            return "GPL-3.0";
        }
        if ("CCBY-SA4.0".equals(normalized)) {
            return "CC-BY-SA-4.0";
        }
        return normalized;
    }

    private static String text(JsonNode node) {
        if (node == null || !node.isString() || node.stringValue().isBlank()) {
            return null;
        }
        return node.stringValue().trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    public record Assessment(
            boolean reusable,
            String exclusionReason,
            List<ForeverDbSource> sources) {}
}
