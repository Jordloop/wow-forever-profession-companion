package com.wowcompanion.profitability.domain;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import com.wowcompanion.shared.application.InvalidRequestException;

public final class EconomicPolicy {
    public enum PricingScenario { LOWEST_ASK, QUANTITY_WEIGHTED_MEDIAN }
    public enum Freshness { FRESH, STALE, UNKNOWN, DISABLED }

    public static final Duration MARKET_WARNING_INTERVAL = Duration.ofHours(2);
    public static final int SALE_CUT_PERCENT = 5;
    private static final Set<String> INVENTORY_INTERVALS = Set.of("1", "3", "7", "14", "30", "disabled");

    private EconomicPolicy() {}

    public static PricingScenario scenario(String value) {
        try {
            return PricingScenario.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new InvalidRequestException("PRICING_SCENARIO_INVALID",
                    "The pricing scenario is not supported.");
        }
    }

    public static void validateInventoryInterval(String interval) {
        if (!INVENTORY_INTERVALS.contains(interval)) {
            throw new InvalidRequestException("INVENTORY_FRESHNESS_INTERVAL_INVALID",
                    "The inventory freshness interval is not supported.");
        }
    }

    public static Freshness marketFreshness(Instant observedAt, Instant now) {
        if (observedAt == null || observedAt.isAfter(now)) return Freshness.UNKNOWN;
        return !observedAt.plus(MARKET_WARNING_INTERVAL).isAfter(now)
                ? Freshness.STALE : Freshness.FRESH;
    }

    public static Freshness inventoryFreshness(Instant updatedAt, String interval, Instant now) {
        validateInventoryInterval(interval);
        if (updatedAt == null) return Freshness.UNKNOWN;
        if ("disabled".equals(interval)) return Freshness.DISABLED;
        return !updatedAt.plus(Duration.ofDays(Long.parseLong(interval))).isAfter(now)
                ? Freshness.STALE : Freshness.FRESH;
    }

    public static BigInteger saleCut(BigInteger gross) {
        return gross.multiply(BigInteger.valueOf(SALE_CUT_PERCENT)).divide(BigInteger.valueOf(100));
    }
}
