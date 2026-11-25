package com.wowcompanion.market.application;

import java.util.Objects;

public record MarketScope(String region, String ruleset, String faction) {
    public MarketScope {
        Objects.requireNonNull(region);
        Objects.requireNonNull(ruleset);
        Objects.requireNonNull(faction);
        if (region.isBlank() || ruleset.isBlank() || faction.isBlank()
                || region.length() > 32 || ruleset.length() > 32 || faction.length() > 32
                || region.contains("|") || ruleset.contains("|") || faction.contains("|")) {
            throw new IllegalArgumentException("Market scope fields are invalid.");
        }
    }

    public String key() {
        return region + "|" + ruleset + "|" + faction;
    }
}
