package com.wowcompanion.synchronization.provider.blizzard;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlizzardClientConfigurationTest {
    @Test
    void bindsCredentialsOnlyToBackendClientConfigurationWithoutMakingRequests() {
        new ApplicationContextRunner()
                .withUserConfiguration(BlizzardClientConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, () -> Clock.fixed(
                        Instant.parse("2026-12-04T16:00:00Z"), Clock.systemUTC().getZone()))
                .withPropertyValues(
                        "app.providers.blizzard.client-id=synthetic-client-id",
                        "app.providers.blizzard.client-secret=synthetic-client-secret")
                .run(context -> {
                    assertTrue(context.isRunning());
                    assertTrue(context.getBean(BlizzardProviderProperties.class).isConfigured());
                    assertFalse(context.getBean(BlizzardProviderProperties.class)
                            .toString().contains("synthetic-client-secret"));
                    assertNotNull(context.getBean(BlizzardOAuthClient.class));
                    assertNotNull(context.getBean(BlizzardCatalogApiClient.class));
                    assertEquals(1, context.getBeanFactory().getBeanNamesForType(
                            java.net.http.HttpClient.class).length);
                });
    }

    @Test
    void treatsEmptyBackendCredentialConfigurationAsNotConfigured() {
        new ApplicationContextRunner()
                .withUserConfiguration(BlizzardClientConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withPropertyValues(
                        "app.providers.blizzard.client-id=",
                        "app.providers.blizzard.client-secret=")
                .run(context -> {
                    assertTrue(context.isRunning());
                    assertFalse(context.getBean(BlizzardProviderProperties.class).isConfigured());
                });
    }
}
