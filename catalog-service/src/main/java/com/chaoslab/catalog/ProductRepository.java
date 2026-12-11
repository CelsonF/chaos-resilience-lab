package com.chaoslab.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import org.springframework.stereotype.Repository;

/** Repositório em memória: o laboratório mede resiliência e custo, não banco de dados. */
@Repository
public class ProductRepository {

    public record ProductRecord(long id, String name, BigDecimal basePrice, int stock) {
    }

    private final Map<Long, ProductRecord> products;

    public ProductRepository(CatalogProperties properties) {
        this.products = LongStream.rangeClosed(1, properties.productCount())
                .mapToObj(id -> new ProductRecord(
                        id,
                        "Produto " + id,
                        BigDecimal.valueOf(10 + (id * 37 % 490)).add(BigDecimal.valueOf(id % 100, 2))
                                .setScale(2, RoundingMode.HALF_UP),
                        (int) (id * 13 % 200)))
                .collect(Collectors.toUnmodifiableMap(ProductRecord::id, Function.identity()));
    }

    public Optional<ProductRecord> findById(long id) {
        return Optional.ofNullable(products.get(id));
    }

    public List<ProductRecord> findAll() {
        return products.values().stream()
                .sorted((a, b) -> Long.compare(a.id(), b.id()))
                .toList();
    }
}
