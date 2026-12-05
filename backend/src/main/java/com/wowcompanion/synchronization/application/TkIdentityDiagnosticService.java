package com.wowcompanion.synchronization.application;

import java.util.List;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogIdentityMapping;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.shared.application.ResourceNotFoundException;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.TkIdentityDiagnostics;
import com.wowcompanion.synchronization.provider.tk.TkIdentityResolver;
import org.springframework.stereotype.Service;

@Service
public class TkIdentityDiagnosticService {
    private final TkIdentityDiagnostics diagnostics;
    private final SyncRepository executions;
    private final CatalogIdentityMapping mappings;

    public TkIdentityDiagnosticService(TkIdentityDiagnostics diagnostics, SyncRepository executions,
                                       CatalogIdentityMapping mappings) {
        this.diagnostics = diagnostics;
        this.executions = executions;
        this.mappings = mappings;
    }

    public List<TkIdentityResolver.Entry> forExecution(UUID id, int limit, int offset) {
        if (limit < 1 || limit > 500 || offset < 0) {
            throw new InvalidRequestException("TK_IDENTITY_PAGE_INVALID",
                    "The identity diagnostic page is outside the allowed range.");
        }
        if (executions.execution(id).isEmpty() && diagnostics.coverage(id).isEmpty()) {
            throw new ResourceNotFoundException(
                    "SYNC_EXECUTION_NOT_FOUND", "Synchronization run was not found.");
        }
        return diagnostics.find(id, limit, offset);
    }

    public void confirm(UUID id, long providerItemId, long canonicalItemId) {
        if (!diagnostics.contains(id, providerItemId)) {
            throw new ResourceNotFoundException(
                    "TK_IDENTITY_DIAGNOSTIC_NOT_FOUND", "The TK identity diagnostic was not found.");
        }
        mappings.confirmTkIdentity(providerItemId, canonicalItemId);
    }

    public Coverage coverage(UUID id) {
        return diagnostics.coverage(id).orElseThrow(() -> new ResourceNotFoundException(
                "TK_IDENTITY_COVERAGE_NOT_FOUND", "TK identity coverage was not recorded."));
    }

    public record Coverage(long totalItems, long resolvedItems, long unresolvedItems) {}
}
