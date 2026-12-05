package com.wowcompanion.catalog.application;

public interface CatalogIdentityMapping {
    void confirmTkIdentity(long providerItemId, long canonicalItemId);
}
