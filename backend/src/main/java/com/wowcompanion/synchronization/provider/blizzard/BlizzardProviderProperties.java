package com.wowcompanion.synchronization.provider.blizzard;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.providers.blizzard")
public record BlizzardProviderProperties(String clientId, String clientSecret) {
    public boolean isConfigured() {
        return hasText(clientId) && hasText(clientSecret);
    }

    @Override
    public String toString() {
        return "BlizzardProviderProperties[configured=" + isConfigured() + "]";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
