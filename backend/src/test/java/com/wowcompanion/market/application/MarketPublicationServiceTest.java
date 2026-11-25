package com.wowcompanion.market.application;

import java.util.List;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.market.persistence.MarketPublicationRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;

class MarketPublicationServiceTest {
    @Test
    void rejectsStagingThatWouldExceedThePerExecutionRowLimit() {
        MarketPublicationRepository repository = mock(MarketPublicationRepository.class);
        CatalogLookup catalog = mock(CatalogLookup.class);
        UUID executionId = UUID.randomUUID();
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        when(repository.stagedRowCount(executionId)).thenReturn(1L);
        MarketPublicationService service = new MarketPublicationService(repository, catalog, 1);

        MarketPublicationValidationException exception = assertThrows(
                MarketPublicationValidationException.class,
                () -> service.stageListings(
                        executionId,
                        market,
                        List.of(new MarketCurrentPublicationPort.Listing(
                                2770, "test-provider", "listing-1", 100, 1L, null, "source"))));

        assertEquals("MARKET_STAGE_ROW_LIMIT", exception.code());
        verify(repository, never()).stageListings(eq(executionId), eq(market), anyList());
        verify(catalog, never()).findByCanonicalIds(org.mockito.ArgumentMatchers.anySet());
    }
}
