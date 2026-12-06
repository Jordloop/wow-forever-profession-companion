package com.wowcompanion.character.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public interface CharacterInventoryRead {
    record Entry(Integer quantity, Instant updatedAt) {}

    Map<Long, Entry> inventoryForCharacter(UUID characterId);
}
