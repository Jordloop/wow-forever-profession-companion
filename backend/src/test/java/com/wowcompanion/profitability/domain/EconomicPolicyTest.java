package com.wowcompanion.profitability.domain;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EconomicPolicyTest {
    @Test
    void freshnessBoundariesAndMissingTimesMatchApprovedPolicies() {
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        assertEquals(EconomicPolicy.Freshness.FRESH,
                EconomicPolicy.marketFreshness(now.minusSeconds(7199), now));
        assertEquals(EconomicPolicy.Freshness.STALE,
                EconomicPolicy.marketFreshness(now.minusSeconds(7200), now));
        assertEquals(EconomicPolicy.Freshness.UNKNOWN, EconomicPolicy.marketFreshness(null, now));
        assertEquals(EconomicPolicy.Freshness.UNKNOWN, EconomicPolicy.marketFreshness(now.plusSeconds(1), now));
        assertEquals(EconomicPolicy.Freshness.FRESH,
                EconomicPolicy.inventoryFreshness(now.minusSeconds(7 * 86400 - 1), "7", now));
        assertEquals(EconomicPolicy.Freshness.STALE,
                EconomicPolicy.inventoryFreshness(now.minusSeconds(7 * 86400), "7", now));
        assertEquals(EconomicPolicy.Freshness.UNKNOWN,
                EconomicPolicy.inventoryFreshness(null, "disabled", now));
        assertEquals(EconomicPolicy.Freshness.DISABLED,
                EconomicPolicy.inventoryFreshness(now, "disabled", now));
    }
}
