package com.chaoslab.order.catalog;

/**
 * Produto como o pedido o enxerga: ao vivo do catálogo, ou o último preço conhecido quando o
 * catálogo falhou (resposta degradada).
 */
public record ProductSnapshot(CatalogProduct product, Source source, String degradedReason) {

    public enum Source {
        LIVE("live"),
        STALE_CACHE("stale-cache");

        private final String header;

        Source(String header) {
            this.header = header;
        }

        public String header() {
            return header;
        }
    }

    public static ProductSnapshot live(CatalogProduct product) {
        return new ProductSnapshot(product, Source.LIVE, null);
    }

    public static ProductSnapshot stale(CatalogProduct product, Throwable cause) {
        return new ProductSnapshot(product, Source.STALE_CACHE, cause.getClass().getSimpleName());
    }

    public boolean degraded() {
        return source == Source.STALE_CACHE;
    }
}
