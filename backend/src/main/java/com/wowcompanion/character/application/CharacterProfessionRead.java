package com.wowcompanion.character.application;

import java.util.Map;
import java.util.UUID;

public interface CharacterProfessionRead {
    Map<String, Integer> professionSkillsForCharacter(UUID characterId);
}
