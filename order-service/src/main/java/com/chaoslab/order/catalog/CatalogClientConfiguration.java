package com.chaoslab.order.catalog;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Dois clientes HTTP para o mesmo catálogo. Partem do {@link RestClient.Builder} do Spring Boot,
 * então ambos geram a métrica {@code http.client.requests}.
 */
@Configuration(proxyBeanMethods = false)
class CatalogClientConfiguration {

    @Bean
    CatalogHttpClient naiveCatalogHttpClient(RestClient.Builder builder, CatalogProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return new CatalogHttpClient(builder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(new JdkClientHttpRequestFactory(httpClient))
                .build());
    }

    @Bean
    CatalogHttpClient resilientCatalogHttpClient(RestClient.Builder builder, CatalogProperties properties) {
        CatalogProperties.Timeouts timeouts = properties.resilient();
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeouts.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeouts.readTimeout());
        return new CatalogHttpClient(builder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build());
    }

}
