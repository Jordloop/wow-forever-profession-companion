package com.wowcompanion.synchronization.domain;

public enum SyncWorkflow {
    CATALOG("catalog", false),
    PROFESSION_REFERENCE("profession-reference", false),
    CURRENT_MARKET("current-market", true),
    HISTORICAL_MARKET("market-history", true);

    private final String key;
    private final boolean marketScoped;

    SyncWorkflow(String key, boolean marketScoped) {
        this.key = key;
        this.marketScoped = marketScoped;
    }

    public String key() {
        return key;
    }

    public boolean marketScoped() {
        return marketScoped;
    }

    public static SyncWorkflow fromKey(String key) {
        for (SyncWorkflow workflow : values()) {
            if (workflow.key.equals(key)) {
                return workflow;
            }
        }
        throw new IllegalArgumentException("Unknown synchronization workflow.");
    }
}
