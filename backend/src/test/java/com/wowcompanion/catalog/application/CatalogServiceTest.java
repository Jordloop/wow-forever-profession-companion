package com.wowcompanion.catalog.application;

import java.time.Instant;
import java.util.List;

import com.wowcompanion.catalog.persistence.CatalogRepository;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class CatalogServiceTest {
    @Test
    void publishesForeverDbCatalogItemsWithoutPerRecordSourceMetadata() {
        CatalogRepository repository = mock(CatalogRepository.class);
        CatalogService service = new CatalogService(
                repository, mock(CatalogLookup.class), mock(ReferenceEffectiveRead.class));
        var batch = new CatalogPublication.Batch(
                "FOREVERDB",
                null,
                Instant.parse("2026-01-01T12:00:00Z"),
                List.of(new CatalogPublication.Item(
                        null,
                        "1001",
                        "Catalog Item",
                        null,
                        "PROVIDER_REPORTED",
                        "ForeverDB.net",
                        false,
                        List.of())));

        assertDoesNotThrow(() -> service.publish(batch));
        verify(repository).publish(batch);
    }
}
