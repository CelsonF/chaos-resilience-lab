package com.chaoslab.order.catalog;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * O "depois". Ordem dos aspectos do Resilience4j (de fora para dentro):
 * Retry → CircuitBreaker → Bulkhead → chamada HTTP com timeout de leitura.
 *
 * <p>O fallback fica só no {@code @Retry}, a camada mais externa. Se ficasse no
 * {@code @CircuitBreaker}, ele engoliria a exceção antes do Retry vê-la e nenhuma nova tentativa
 * aconteceria.
 */
@Component
public class ResilientCatalogGateway implements CatalogGateway {

    static final String CATALOG = "catalog";

    private final CatalogHttpClient client;
    private final Map<Long, CatalogProduct> lastKnownProducts = new ConcurrentHashMap<>();

    public ResilientCatalogGateway(@Qualifier("resilientCatalogHttpClient") CatalogHttpClient client) {
        this.client = client;
    }

    @Override
    @Retry(name = CATALOG, fallbackMethod = "lastKnownProduct")
    @CircuitBreaker(name = CATALOG)
    @Bulkhead(name = CATALOG)
    public ProductSnapshot fetchProduct(long productId) {
        CatalogProduct product = client.fetchProduct(productId);
        lastKnownProducts.put(productId, product);
        return ProductSnapshot.live(product);
    }

    private ProductSnapshot lastKnownProduct(long productId, Throwable cause) {
        if (cause instanceof ProductNotFoundException notFound) {
            throw notFound;
        }
        CatalogProduct cached = lastKnownProducts.get(productId);
        if (cached == null) {
            throw new CatalogUnavailableException(productId, cause);
        }
        return ProductSnapshot.stale(cached, cause);
    }
}
