package com.wowcompanion.synchronization.provider.tk;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

import com.wowcompanion.synchronization.persistence.TkMarketPollLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class TkClientConfiguration {
    @Bean
    TkApiClient tkApiClient(ObjectMapper mapper, Clock clock, TkMarketPollLimiter limiter) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return new TkApiClient(http, mapper, clock, limiter);
    }
}
