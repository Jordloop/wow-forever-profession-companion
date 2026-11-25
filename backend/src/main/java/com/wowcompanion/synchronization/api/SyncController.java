package com.wowcompanion.synchronization.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.synchronization.application.SyncService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SyncController {
    private final SyncService service;

    public SyncController(SyncService service) {
        this.service = service;
    }

    @GetMapping("/sync/status")
    public List<Map<String, Object>> status() {
        return service.status();
    }

    @GetMapping("/sync/attempts")
    public List<Map<String, Object>> attempts() {
        return service.attempts();
    }
}
