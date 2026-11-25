package com.wowcompanion.reference.application;

import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.wowcompanion.reference.persistence.ReferenceRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReferenceService implements ProfessionReferencePublication {
    private static final int MAX_STAGE_BATCH_SIZE = 500;

    public record CorrectionCommand(String subjectType, String subjectKey, String fieldName,
                                    String correctedValue, String evidenceNote,
                                    String verificationStatus) {}

    private final ReferenceRepository repository;

    public ReferenceService(ReferenceRepository repository) {
        this.repository = repository;
    }

    public List<Map<String, Object>> corrections() {
        return repository.corrections();
    }

    public List<Map<String, Object>> professionReference(String profession) {
        return repository.professionReference(profession);
    }

    @Override
    @Transactional
    public void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<ProfessionReferencePublication.Entry> entries) {
        validateBatchMetadata(executionId, provider, sourceObservedAt, retrievedAt);
        if (entries.isEmpty() || entries.size() > MAX_STAGE_BATCH_SIZE) {
            throw new InvalidRequestException(
                    "REFERENCE_STAGE_BATCH_INVALID", "The profession reference stage batch is invalid.");
        }
        entries.forEach(ReferenceService::validateEntry);
        repository.stage(executionId, provider, sourceObservedAt, retrievedAt, entries);
    }

    @Override
    @Transactional
    public void publish(ProfessionReferencePublication.Batch batch) {
        validateBatchMetadata(
                batch.executionId(), batch.provider(), batch.sourceObservedAt(), batch.retrievedAt());
        if (batch.entries().isEmpty()) {
            throw new InvalidRequestException("REFERENCE_BATCH_INVALID",
                    "The profession reference batch is incomplete.");
        }
        batch.entries().forEach(ReferenceService::validateEntry);
        repository.publish(batch);
    }

    @Override
    @Transactional
    public void discardStaging(UUID executionId) {
        repository.discardStaging(executionId);
    }

    @Transactional
    public Map<String, Object> correction(CorrectionCommand command) {
        if (command.subjectType() == null || command.subjectKey() == null
                || command.fieldName() == null) {
            throw new InvalidRequestException("CORRECTION_FIELDS_REQUIRED",
                    "Subject, key and field are required.");
        }
        repository.saveCorrection(command.subjectType(), command.subjectKey(), command.fieldName(),
                command.correctedValue(), command.evidenceNote(),
                command.verificationStatus() == null ? "UNVERIFIED" : command.verificationStatus());
        return Map.of("subjectType", command.subjectType(),
                "subjectKey", command.subjectKey(), "fieldName", command.fieldName(),
                "precedence", "MANUAL");
    }

    private static void validateBatchMetadata(
            UUID executionId, String provider, Instant sourceObservedAt, Instant retrievedAt) {
        if (executionId == null || provider == null || provider.isBlank()
                || sourceObservedAt == null || retrievedAt == null
                || sourceObservedAt.isAfter(retrievedAt)) {
            throw new InvalidRequestException("REFERENCE_BATCH_INVALID",
                    "The profession reference batch metadata is incomplete.");
        }
    }

    private static void validateEntry(ProfessionReferencePublication.Entry entry) {
        if (entry.profession() == null || entry.subjectType() == null
                || entry.subjectKey() == null || entry.displayName() == null
                || entry.profession().isBlank() || entry.subjectType().isBlank()
                || entry.subjectKey().isBlank() || entry.displayName().isBlank()
                || entry.minimumSkill() != null && entry.minimumSkill() < 0
                || entry.rankCap() != null && entry.rankCap() < 0
                || entry.verificationStatus() == null || entry.verificationStatus().isBlank()
                || entry.provenance() == null || entry.provenance().isBlank()) {
            throw new InvalidRequestException("REFERENCE_ENTRY_INVALID",
                    "A profession reference entry failed validation.");
        }
    }
}
