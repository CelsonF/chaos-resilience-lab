package com.chaoslab.order.quote;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * @param degraded verdadeiro quando o preço veio do cache porque o catálogo falhou
 */
public record Quote(
        long productId,
        String productName,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal total,
        Instant priceAsOf,
        boolean degraded,
        String degradedReason) {
}
