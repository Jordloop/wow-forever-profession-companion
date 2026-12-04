package com.wowcompanion.synchronization.provider.foreverdb;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.providers.foreverdb")
public record ForeverDbProviderProperties(String apiKey) {
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        return "ForeverDbProviderProperties[configured=" + isConfigured() + "]";
    }
}
