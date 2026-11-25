package com.wowcompanion.reference.persistence;

import java.util.List;
import java.util.Map;

public interface ReferenceRepository {
    List<Map<String, Object>> corrections();

    List<Map<String, Object>> professionReference(String profession);

    void saveCorrection(String subjectType, String subjectKey, String fieldName,
                        String correctedValue, String evidenceNote, String verificationStatus);
}
