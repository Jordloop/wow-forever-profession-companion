package com.wowcompanion.synchronization.persistence;

import java.util.List;
import java.util.Map;

public interface SyncRepository {
    List<Map<String, Object>> status();

    List<Map<String, Object>> attempts();
}
