package com.wowcompanion.reference.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.reference.application.ReferenceService;
import com.wowcompanion.shared.application.InvalidRequestException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
                                    String verificationStatus, String profession,
                                    String contextKey, String evidenceKind,
                                    String evidenceUrl) {}

    public record GatheringAssertionRequest(
            String profession,
            Long canonicalItemId,
            Integer minimumSkill,
            String eligibilityStatus,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {}

    public record PromotionRequest(boolean promoted) {}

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
        if (request.verificationStatus() != null
                && !"UNVERIFIED".equals(request.verificationStatus())) {
            throw new InvalidRequestException(
                    "CORRECTION_CONFIRMATION_REQUIRED",
                    "Corrections are unverified until explicitly confirmed.");
        }
        return service.correction(command(request));
    }

    @PutMapping("/reference/corrections/{id}")
    public Map<String, Object> updateCorrection(
            @PathVariable long id, @RequestBody CorrectionRequest request) {
        return service.updateCorrection(id, command(request));
    }

    @PutMapping("/reference/corrections/{id}/resolve")
    public Map<String, Object> resolveCorrection(
            @PathVariable long id, @RequestBody CorrectionRequest request) {
        return service.resolveCorrection(id, command(request));
    }

    @PutMapping("/reference/corrections/{id}/confirm")
    public Map<String, Object> confirmCorrection(@PathVariable long id) {
        service.confirmCorrection(id);
        return Map.of("id", id, "verificationStatus", "USER_CONFIRMED");
    }

    @DeleteMapping("/reference/corrections/{id}")
    public void removeCorrection(@PathVariable long id) {
        service.removeCorrection(id);
    }

    @GetMapping("/reference/gathering-assertions")
    public List<Map<String, Object>> gatheringAssertions(
            @RequestParam(defaultValue = "") String profession) {
        return service.gatheringAssertions(profession);
    }

    @PutMapping("/reference/gathering-assertions")
    public Map<String, Object> gatheringAssertion(
            @RequestBody GatheringAssertionRequest request) {
        return service.gatheringAssertion(new ReferenceService.GatheringAssertionCommand(
                request.profession(), request.canonicalItemId(), request.minimumSkill(),
                request.eligibilityStatus(), request.evidenceKind(),
                request.evidenceUrl(), request.evidenceNote()));
    }

    @PutMapping("/reference/gathering-assertions/{id}/confirm")
    public Map<String, Object> confirmGatheringAssertion(@PathVariable long id) {
        service.confirmGatheringAssertion(id);
        return Map.of("id", id, "verificationStatus", "USER_CONFIRMED");
    }

    @PutMapping("/reference/gathering-assertions/{id}/promotion")
    public Map<String, Object> promoteGatheringAssertion(
            @PathVariable long id, @RequestBody PromotionRequest request) {
        service.promoteGatheringAssertion(id, request.promoted());
        return Map.of("id", id, "promoted", request.promoted());
    }

    @DeleteMapping("/reference/gathering-assertions/{id}")
    public void removeGatheringAssertion(@PathVariable long id) {
        service.removeGatheringAssertion(id);
    }

    private static ReferenceService.CorrectionCommand command(CorrectionRequest request) {
        return new ReferenceService.CorrectionCommand(
                request.profession(), request.subjectType(), request.contextKey(),
                request.subjectKey(), request.fieldName(), request.correctedValue(),
                request.evidenceKind(), request.evidenceUrl(), request.evidenceNote());
    }
}
