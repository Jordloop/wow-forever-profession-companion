package com.wowcompanion.character.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;

import com.wowcompanion.character.application.CharacterService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class CharacterController {
    public record CharacterRequest(String name, List<ProfessionRequest> professions) {}
    public record ProfessionRequest(String profession, Integer skillLevel, Integer rankCap) {}
    public record CharacterNameRequest(String name) {}
    public record ProfessionUpdateRequest(Integer skillLevel, Integer rankCap) {}
    public record GoalRequest(Integer targetSkill, String strategy) {}
    public record InventoryUpdate(Long itemId, Integer quantity, Boolean remove) {}
    public record ProfileProfessionRequest(String profession, Integer skillLevel, Integer rankCap,
                                           Integer targetSkill, String strategy, Boolean remove,
                                           Boolean clearGoal) {}
    public record ProfileUpdateRequest(String name, List<ProfileProfessionRequest> professions) {}

    private final CharacterService service;

    public CharacterController(CharacterService service) {
        this.service = service;
    }

    @GetMapping("/characters")
    public List<Map<String, Object>> characters() {
        return service.characters();
    }

    @PostMapping("/characters")
    public Map<String, Object> createCharacter(@RequestBody CharacterRequest request) {
        List<CharacterService.ProfessionCommand> professions = null;
        if (request != null && request.professions() != null) {
            professions = new ArrayList<>(request.professions().size());
            for (ProfessionRequest value : request.professions()) {
                professions.add(value == null ? null : new CharacterService.ProfessionCommand(
                        value.profession(), value.skillLevel(), value.rankCap()));
            }
        }
        return service.createCharacter(
                new CharacterService.CreateCharacterCommand(
                        request == null ? null : request.name(), professions));
    }

    @GetMapping("/characters/{characterId}")
    public Map<String, Object> character(@PathVariable UUID characterId) {
        return service.character(characterId);
    }

    @PutMapping("/characters/{characterId}")
    public Map<String, Object> updateCharacter(@PathVariable UUID characterId,
                                               @RequestBody CharacterNameRequest request) {
        return service.updateCharacter(characterId, request == null ? null : request.name());
    }

    @PutMapping("/characters/{characterId}/profile")
    public Map<String, Object> updateProfile(@PathVariable UUID characterId,
                                             @RequestBody ProfileUpdateRequest request) {
        List<CharacterService.ProfileProfession> professions = null;
        if (request != null && request.professions() != null) {
            professions = request.professions().stream().map(value -> value == null ? null
                    : new CharacterService.ProfileProfession(value.profession(), value.skillLevel(),
                            value.rankCap(), value.targetSkill(), value.strategy(), value.remove(),
                            value.clearGoal()))
                    .toList();
        }
        return service.updateProfile(characterId,
                request == null ? null : new CharacterService.ProfileUpdate(request.name(), professions));
    }

    @GetMapping("/inventory/totals")
    public List<Map<String, Object>> inventoryTotals(
            @RequestParam(required = false) Integer limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String search,
            HttpServletResponse response) {
        if (limit == null && offset == 0 && search == null) return service.inventoryTotals();
        CharacterService.InventoryTotalsPage page =
                service.inventoryTotals(limit == null ? 25 : limit, offset, search);
        response.setHeader("X-Inventory-Totals-Paginated", "true");
        response.setHeader("X-Inventory-Totals-Count", Long.toString(page.totalCount()));
        if (search != null) response.setHeader("X-Inventory-Totals-Filtered", "true");
        return page.items();
    }

    @PutMapping("/characters/{characterId}/inventory/{itemId}")
    public Map<String, Object> inventory(@PathVariable UUID characterId,
                                         @PathVariable long itemId,
                                         @RequestBody Map<String, Integer> request) {
        return service.inventory(characterId, itemId,
                request == null ? null : request.get("quantity"));
    }

    @PutMapping({"/characters/{characterId}/inventory", "/characters/{characterId}/inventory/changes"})
    public Map<String, Object> inventoryBulk(@PathVariable UUID characterId,
                                              @RequestBody List<InventoryUpdate> updates) {
        List<CharacterService.InventoryUpdate> commands = null;
        if (updates != null) {
            commands = new ArrayList<>(updates.size());
            for (InventoryUpdate update : updates) {
                commands.add(update == null ? null
                        : new CharacterService.InventoryUpdate(update.itemId(), update.quantity(),
                                update.remove()));
            }
        }
        return service.inventoryBulk(characterId, commands);
    }

    @PutMapping("/characters/{characterId}/professions/{profession}")
    public Map<String, Object> profession(@PathVariable UUID characterId,
                                          @PathVariable String profession,
                                          @RequestBody ProfessionUpdateRequest request) {
        return service.profession(characterId, profession,
                request == null ? null : request.skillLevel(),
                request == null ? null : request.rankCap());
    }

    @DeleteMapping("/characters/{characterId}/professions/{profession}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeProfession(@PathVariable UUID characterId,
                                 @PathVariable String profession) {
        service.removeProfession(characterId, profession);
    }

    @PutMapping("/characters/{characterId}/goals/{profession}")
    public Map<String, Object> goal(@PathVariable UUID characterId,
                                    @PathVariable String profession,
                                    @RequestBody GoalRequest request) {
        return service.goal(characterId, profession,
                request == null ? null : request.targetSkill(),
                request == null ? null : request.strategy());
    }

    @DeleteMapping("/characters/{characterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCharacter(@PathVariable UUID characterId) {
        service.deleteCharacter(characterId);
    }
}
