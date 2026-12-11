package com.chaoslab.order.catalog;

/** 404 do catálogo: erro do cliente, não falha do catálogo — não abre circuito nem gera retry. */
public class ProductNotFoundException extends RuntimeException {

    public ProductNotFoundException(long productId) {
        super("Produto " + productId + " não existe no catálogo");
    }
}
