package com.wowcompanion.synchronization.application;

import java.util.List;
import java.util.Map;

import com.wowcompanion.synchronization.persistence.SyncRepository;
import org.springframework.stereotype.Service;

@Service
public class SyncService {
    private final SyncRepository repository;

    public SyncService(SyncRepository repository) {
        this.repository = repository;
    }

    public List<Map<String, Object>> status() {
        return repository.status();
    }

    public List<Map<String, Object>> attempts() {
        return repository.attempts();
    }
}
