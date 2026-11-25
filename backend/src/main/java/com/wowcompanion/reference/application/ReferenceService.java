package com.wowcompanion.reference.application;

import java.util.List;
import java.util.Map;

import com.wowcompanion.reference.persistence.ReferenceRepository;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReferenceService {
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
}
