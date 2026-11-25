package com.wowcompanion.synchronization.domain;

import java.util.Objects;

public record MarketIdentity(String region, String ruleset, String faction) {
    public MarketIdentity {
        Objects.requireNonNull(region);
        Objects.requireNonNull(ruleset);
        Objects.requireNonNull(faction);
        if (region.isBlank() || ruleset.isBlank() || faction.isBlank()
                || region.length() > 32 || ruleset.length() > 32 || faction.length() > 32
                || region.contains("|") || ruleset.contains("|") || faction.contains("|")) {
            throw new IllegalArgumentException("Market identity fields are invalid.");
        }
    }

    public String key() {
        return region + "|" + ruleset + "|" + faction;
    }
}
