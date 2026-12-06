package com.wowcompanion.synchronization.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.persistence.TkHistoryCache;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TkHistoryPublisher {
    private final MarketHistoryPublication publication;
    private final TkHistoryCache cache;

    public TkHistoryPublisher(MarketHistoryPublication publication, TkHistoryCache cache) {
        this.publication = publication;
        this.cache = cache;
    }

    @Transactional
    public void publish(MarketScope market, long canonicalItemId, long providerItemId,
                        Instant retrievedAt, List<NormalizedBatch.HistoricalObservation> points) {
        List<MarketHistoryPublication.Observation> observations = points.stream()
                .map(point -> new MarketHistoryPublication.Observation(
                        point.canonicalItemId(), point.observedAt(), point.minimumUnitPriceCopper(),
                        point.listingWeightedMedianCopper(), point.quantityWeightedMedianCopper(),
                        point.verifiedMaximumUnitPriceCopper(), point.listingCount(),
                        point.totalSupply(), point.supplyComplete(), point.medianMethod(),
                        point.provenance()))
                .toList();
        publication.publish(new MarketHistoryPublication.Batch(
                market, "TK", retrievedAt, observations, retrievedAt.minus(Duration.ofDays(30))));
        cache.markFetched(market.key(), canonicalItemId, providerItemId, retrievedAt);
    }
}
