package com.wowcompanion.synchronization.provider.foreverdb;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

import com.wowcompanion.synchronization.persistence.ForeverDbDailyRequestBudget;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ForeverDbProviderProperties.class)
public class ForeverDbClientConfiguration {
    @Bean("foreverDbHttpClient")
    HttpClient foreverDbHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Bean
    ForeverDbRightsPolicy foreverDbRightsPolicy() {
        return new ForeverDbRightsPolicy();
    }

    @Bean
    ForeverDbApiClient foreverDbApiClient(
            ForeverDbProviderProperties properties,
            @Qualifier("foreverDbHttpClient")
            HttpClient foreverDbHttpClient,
            ObjectMapper objectMapper,
            Clock synchronizationClock,
            ForeverDbDailyRequestBudget requestBudget) {
        return new ForeverDbApiClient(
                properties, foreverDbHttpClient, objectMapper, synchronizationClock,
                requestBudget);
    }
}
