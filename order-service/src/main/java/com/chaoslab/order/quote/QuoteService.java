package com.chaoslab.order.quote;

import java.math.BigDecimal;

import com.chaoslab.order.catalog.CatalogGateway;
import com.chaoslab.order.catalog.CatalogProduct;
import com.chaoslab.order.catalog.ProductSnapshot;
import org.springframework.stereotype.Service;

@Service
public class QuoteService {

    public QuotedProduct quote(CatalogGateway catalog, long productId, int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity deve ser maior que zero");
        }
        ProductSnapshot snapshot = catalog.fetchProduct(productId);
        CatalogProduct product = snapshot.product();
        Quote quote = new Quote(
                product.id(),
                product.name(),
                quantity,
                product.price(),
                product.price().multiply(BigDecimal.valueOf(quantity)),
                product.priceAsOf(),
                snapshot.degraded(),
                snapshot.degradedReason());
        return new QuotedProduct(quote, snapshot.source());
    }

    public record QuotedProduct(Quote quote, ProductSnapshot.Source source) {
    }
}
