package com.chaoslab.order.catalog;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * O "antes": sem timeout, sem retry, sem circuit breaker, sem fallback. Toda falha ou lentidão do
 * catálogo chega inteira ao cliente.
 */
@Component
public class NaiveCatalogGateway implements CatalogGateway {

    private final CatalogHttpClient client;

    public NaiveCatalogGateway(@Qualifier("naiveCatalogHttpClient") CatalogHttpClient client) {
        this.client = client;
    }

    @Override
    public ProductSnapshot fetchProduct(long productId) {
        return ProductSnapshot.live(client.fetchProduct(productId));
    }
}
