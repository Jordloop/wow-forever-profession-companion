package com.wowcompanion.reference.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.reference.application.ReferenceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ReferenceController {
    public record CorrectionRequest(String subjectType, String subjectKey, String fieldName,
                                    String correctedValue, String evidenceNote,
                                    String verificationStatus) {}

    private final ReferenceService service;

    public ReferenceController(ReferenceService service) {
        this.service = service;
    }

    @GetMapping("/reference/corrections")
    public List<Map<String, Object>> corrections() {
        return service.corrections();
    }

    @GetMapping("/reference/professions")
    public List<Map<String, Object>> professionReference(
            @RequestParam(defaultValue = "") String profession) {
        return service.professionReference(profession);
    }

    @PutMapping("/reference/corrections")
    public Map<String, Object> correction(@RequestBody CorrectionRequest request) {
        return service.correction(new ReferenceService.CorrectionCommand(
                request.subjectType(), request.subjectKey(), request.fieldName(),
                request.correctedValue(), request.evidenceNote(), request.verificationStatus()));
    }
}
