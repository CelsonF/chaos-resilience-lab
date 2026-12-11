package com.chaoslab.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

@Service
public class PricingService {

    private final ProductRepository repository;
    private final int workIterations;

    public PricingService(ProductRepository repository, CatalogProperties properties) {
        this.repository = repository;
        this.workIterations = properties.pricingWorkIterations();
    }

    public Product priceOf(long id) {
        return repository.findById(id)
                .map(this::price)
                .orElseThrow(() -> new ProductNotFoundException(id));
    }

    public List<Product> catalog() {
        return repository.findAll().stream().map(this::price).toList();
    }

    private Product price(ProductRepository.ProductRecord product) {
        // O desconto sai do hash, então o trabalho de CPU não pode ser descartado pelo JIT.
        int discountBasisPoints = Math.floorMod(pricingRulesDigest(product.id()), 300);
        BigDecimal price = product.basePrice()
                .multiply(BigDecimal.valueOf(10_000 - discountBasisPoints))
                .divide(BigDecimal.valueOf(10_000), 2, RoundingMode.HALF_UP);
        return new Product(product.id(), product.name(), price, product.stock(), Instant.now());
    }

    private int pricingRulesDigest(long seed) {
        if (workIterations <= 0) {
            return 0;
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] state = ByteBuffer.allocate(Long.BYTES).putLong(seed).array();
            for (int i = 0; i < workIterations; i++) {
                state = sha.digest(state);
            }
            return ByteBuffer.wrap(state).getInt();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
