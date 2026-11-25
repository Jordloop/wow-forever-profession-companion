package com.wowcompanion.synchronization.api;

import java.util.List;
import java.util.UUID;

import com.wowcompanion.synchronization.api.SyncContracts.ExecutionView;
import com.wowcompanion.synchronization.api.SyncContracts.MarketScopeRequest;
import com.wowcompanion.synchronization.api.SyncContracts.ProviderAttemptView;
import com.wowcompanion.synchronization.api.SyncContracts.WorkflowStatus;
import com.wowcompanion.synchronization.application.SyncService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SyncController {
    private final SyncService service;

    public SyncController(SyncService service) {
        this.service = service;
    }

    @GetMapping("/sync/status")
    public List<WorkflowStatus> status() {
        return service.status();
    }

    @PostMapping("/sync/{workflow}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ExecutionView trigger(
            @PathVariable String workflow,
            @RequestBody(required = false) MarketScopeRequest request) {
        return service.trigger(workflow, request);
    }

    @GetMapping("/sync/executions")
    public List<ExecutionView> executions(
            @RequestParam(required = false) String workflow,
            @RequestParam(required = false) String datasetKey,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return service.executions(workflow, datasetKey, limit, offset);
    }

    @GetMapping("/sync/runs/{id}")
    public ExecutionView execution(@PathVariable UUID id) {
        return service.execution(id);
    }

    @GetMapping("/sync/runs/{id}/attempts")
    public List<ProviderAttemptView> attempts(@PathVariable UUID id) {
        return service.attempts(id);
    }

    @GetMapping("/sync/attempts")
    public List<ProviderAttemptView> attempts(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return service.attempts(limit, offset);
    }
}
