package com.chaoslab.order.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;

/**
 * Chamada HTTP crua ao catálogo, sem nenhuma proteção. Erros 5xx viram
 * {@link org.springframework.web.client.HttpServerErrorException} e timeouts viram
 * {@link org.springframework.web.client.ResourceAccessException}.
 */
public class CatalogHttpClient {

    private final RestClient restClient;

    public CatalogHttpClient(RestClient restClient) {
        this.restClient = restClient;
    }

    public CatalogProduct fetchProduct(long productId) {
        return restClient.get()
                .uri("/products/{id}", productId)
                .retrieve()
                .onStatus(status -> status.isSameCodeAs(HttpStatus.NOT_FOUND), (request, response) -> {
                    throw new ProductNotFoundException(productId);
                })
                .body(CatalogProduct.class);
    }
}
