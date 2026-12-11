package com.chaoslab.order.catalog;

/** O catálogo falhou e não há preço conhecido em cache para degradar com segurança. */
public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(long productId, Throwable cause) {
        super("Catálogo indisponível e sem preço em cache para o produto " + productId, cause);
    }
}
