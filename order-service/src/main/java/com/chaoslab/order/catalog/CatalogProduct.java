package com.chaoslab.order.catalog;

import java.math.BigDecimal;
import java.time.Instant;

public record CatalogProduct(long id, String name, BigDecimal price, int stock, Instant priceAsOf) {
}
