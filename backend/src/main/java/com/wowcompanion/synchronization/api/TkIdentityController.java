package com.wowcompanion.synchronization.api;

import java.util.List;
import java.util.UUID;

import com.wowcompanion.synchronization.application.TkIdentityDiagnosticService;
import com.wowcompanion.synchronization.provider.tk.TkIdentityResolver;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sync/runs/{id}/tk-identities")
public class TkIdentityController {
    private final TkIdentityDiagnosticService service;

    public TkIdentityController(TkIdentityDiagnosticService service) {
        this.service = service;
    }

    @GetMapping
    public List<TkIdentityResolver.Entry> list(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return service.forExecution(id, limit, offset);
    }

    @GetMapping("/coverage")
    public TkIdentityDiagnosticService.Coverage coverage(@PathVariable UUID id) {
        return service.coverage(id);
    }

    @PostMapping("/{providerItemId}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@PathVariable UUID id, @PathVariable long providerItemId,
                        @RequestBody Confirmation confirmation) {
        service.confirm(id, providerItemId, confirmation.canonicalItemId());
    }

    public record Confirmation(long canonicalItemId) {}
}
