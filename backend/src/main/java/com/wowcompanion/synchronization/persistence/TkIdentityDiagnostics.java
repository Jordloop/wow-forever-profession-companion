package com.wowcompanion.synchronization.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.wowcompanion.synchronization.provider.tk.TkIdentityResolver;
import com.wowcompanion.synchronization.application.TkIdentityDiagnosticService.Coverage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class TkIdentityDiagnostics {
    private final JdbcTemplate jdbc;

    public TkIdentityDiagnostics(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void record(UUID executionId, TkIdentityResolver.Resolution resolution) {
        long resolved = resolution.entries().stream().filter(TkIdentityResolver.Entry::resolved).count();
        jdbc.update("""
                INSERT INTO tk_identity_coverage (execution_id, total_items, resolved_items)
                VALUES (?, ?, ?)
                ON CONFLICT (execution_id) DO UPDATE
                    SET total_items = EXCLUDED.total_items, resolved_items = EXCLUDED.resolved_items
                """, executionId, resolution.entries().size(), resolved);
        jdbc.update("DELETE FROM tk_identity_diagnostic WHERE execution_id = ?", executionId);
        List<TkIdentityResolver.Entry> issues = resolution.entries().stream()
                .filter(entry -> !entry.resolved())
                .toList();
        if (!issues.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO tk_identity_diagnostic
                        (execution_id, provider_item_id, provider_name, canonical_item_id,
                         catalog_name, candidate_canonical_item_id, candidate_name, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, issues, 500, (statement, entry) -> {
                statement.setObject(1, executionId);
                statement.setLong(2, entry.providerItemId());
                statement.setString(3, entry.providerName());
                statement.setObject(4, entry.canonicalItemId());
                statement.setString(5, entry.catalogName());
                statement.setObject(6, entry.candidateCanonicalItemId());
                statement.setString(7, entry.candidateName());
                statement.setString(8, entry.status().name());
            });
        }
    }

    public Optional<Coverage> coverage(UUID executionId) {
        return jdbc.query("""
                SELECT total_items, resolved_items FROM tk_identity_coverage WHERE execution_id = ?
                UNION ALL
                SELECT publication.source_item_count, publication.mapped_item_count
                FROM market_current_publication current
                JOIN market_publication publication ON publication.id = current.publication_id
                WHERE publication.execution_id = ? AND publication.source_provider = 'TK'
                  AND publication.source_item_count IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM tk_identity_coverage WHERE execution_id = ?)
                """, (rs, row) -> new Coverage(rs.getLong("total_items"),
                        rs.getLong("resolved_items"),
                        rs.getLong("total_items") - rs.getLong("resolved_items")),
                executionId, executionId, executionId)
                .stream().findFirst();
    }

    public List<TkIdentityResolver.Entry> find(UUID executionId, int limit, int offset) {
        return jdbc.query("""
                SELECT provider_item_id, provider_name, canonical_item_id, catalog_name,
                       candidate_canonical_item_id, candidate_name, status
                FROM tk_identity_diagnostic
                WHERE execution_id = ?
                UNION ALL
                SELECT diagnostic.provider_item_id, diagnostic.provider_name,
                       diagnostic.canonical_item_id, diagnostic.catalog_name,
                       diagnostic.candidate_canonical_item_id, diagnostic.candidate_name, diagnostic.status
                FROM market_current_publication current
                JOIN market_publication publication ON publication.id = current.publication_id
                JOIN market_identity_diagnostic diagnostic ON diagnostic.publication_id = publication.id
                WHERE publication.execution_id = ?
                  AND NOT EXISTS (SELECT 1 FROM tk_identity_coverage WHERE execution_id = ?)
                ORDER BY provider_item_id
                LIMIT ? OFFSET ?
                """, (rs, row) -> new TkIdentityResolver.Entry(
                        rs.getLong("provider_item_id"), rs.getString("provider_name"),
                        rs.getObject("canonical_item_id", Long.class), rs.getString("catalog_name"),
                        rs.getObject("candidate_canonical_item_id", Long.class),
                        rs.getString("candidate_name"),
                        TkIdentityResolver.Status.valueOf(rs.getString("status"))),
                executionId, executionId, executionId, limit, offset);
    }

    public boolean contains(UUID executionId, long providerItemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM tk_identity_diagnostic
                    WHERE execution_id = ? AND provider_item_id = ?
                    UNION ALL
                    SELECT 1 FROM market_current_publication current
                    JOIN market_publication publication ON publication.id = current.publication_id
                    JOIN market_identity_diagnostic diagnostic ON diagnostic.publication_id = publication.id
                    WHERE publication.execution_id = ? AND diagnostic.provider_item_id = ?
                )
                """, Boolean.class, executionId, providerItemId, executionId, providerItemId));
    }
}
