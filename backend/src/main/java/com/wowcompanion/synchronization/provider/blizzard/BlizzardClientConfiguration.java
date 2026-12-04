package com.wowcompanion.synchronization.provider.blizzard;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BlizzardProviderProperties.class)
public class BlizzardClientConfiguration {
    @Bean("blizzardHttpClient")
    HttpClient blizzardHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Bean
    BlizzardOAuthClient blizzardOAuthClient(
            BlizzardProviderProperties properties,
            @Qualifier("blizzardHttpClient") HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock synchronizationClock) {
        return new BlizzardOAuthClient(
                properties, httpClient, objectMapper, synchronizationClock);
    }

    @Bean
    BlizzardCatalogApiClient blizzardCatalogApiClient(
            BlizzardOAuthClient oauthClient,
            @Qualifier("blizzardHttpClient") HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock synchronizationClock) {
        return new BlizzardCatalogApiClient(
                oauthClient, httpClient, objectMapper, synchronizationClock);
    }
}
