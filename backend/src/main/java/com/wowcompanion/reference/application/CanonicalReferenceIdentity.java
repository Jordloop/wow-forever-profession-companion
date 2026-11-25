package com.wowcompanion.reference.application;

import com.wowcompanion.shared.application.InvalidRequestException;

public final class CanonicalReferenceIdentity {
    public static final String GATHERING_CONTEXT = "activity:GATHERING";
    private static final String RECIPE_MATERIAL_PREFIX = "recipe:";

    private CanonicalReferenceIdentity() {}

    public static String gatheringContext() {
        return GATHERING_CONTEXT;
    }

    public static String recipeMaterialContext(String canonicalRecipeId) {
        requireRecipeId(canonicalRecipeId);
        return RECIPE_MATERIAL_PREFIX + canonicalRecipeId.length() + ":" + canonicalRecipeId;
    }

    public static String recipeIdFromMaterialContext(String contextKey) {
        if (contextKey == null || !contextKey.startsWith(RECIPE_MATERIAL_PREFIX)) {
            throw invalidIdentity();
        }
        int separator = contextKey.indexOf(':', RECIPE_MATERIAL_PREFIX.length());
        if (separator < 0) {
            throw invalidIdentity();
        }
        String lengthValue = contextKey.substring(RECIPE_MATERIAL_PREFIX.length(), separator);
        String recipeId = contextKey.substring(separator + 1);
        try {
            if (Integer.parseInt(lengthValue) != recipeId.length()) {
                throw invalidIdentity();
            }
        } catch (NumberFormatException exception) {
            throw invalidIdentity();
        }
        requireRecipeId(recipeId);
        return recipeId;
    }

    public static String serialize(ReferenceEffectiveRead.Identity identity) {
        return component(identity.profession())
                + component(identity.subjectType())
                + component(identity.contextKey())
                + component(identity.subjectKey());
    }

    public static String requireProfession(String profession) {
        if (!"Mining".equals(profession) && !"Herbalism".equals(profession)) {
            throw new InvalidRequestException(
                    "REFERENCE_PROFESSION_INVALID", "The profession is not supported.");
        }
        return profession;
    }

    public static String requireRecipeId(String canonicalRecipeId) {
        if (canonicalRecipeId == null || !canonicalRecipeId.matches("[A-Za-z0-9._-]{1,64}")) {
            throw invalidIdentity();
        }
        return canonicalRecipeId;
    }

    private static InvalidRequestException invalidIdentity() {
        return new InvalidRequestException(
                "REFERENCE_IDENTITY_INVALID", "The reference subject identity is invalid.");
    }

    private static String component(String value) {
        return value.length() + ":" + value;
    }
}
