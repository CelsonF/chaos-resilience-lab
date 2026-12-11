package com.chaoslab.order.catalog;

public interface CatalogGateway {

    ProductSnapshot fetchProduct(long productId);
}
