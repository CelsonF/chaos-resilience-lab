package com.chaoslab.order.catalog;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param baseUrl   endereço do catalog-service
 * @param resilient timeouts usados só pelo caminho resiliente; o ingênuo espera o quanto for preciso
 */
@ConfigurationProperties("catalog")
public record CatalogProperties(
        @DefaultValue("http://localhost:8081") URI baseUrl,
        @DefaultValue Timeouts resilient) {

    public record Timeouts(
            @DefaultValue("250ms") Duration connectTimeout,
            @DefaultValue("200ms") Duration readTimeout) {
    }
}
