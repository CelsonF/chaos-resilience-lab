package com.chaoslab.catalog;

import java.math.BigDecimal;
import java.time.Instant;

public record Product(long id, String name, BigDecimal price, int stock, Instant priceAsOf) {
}
