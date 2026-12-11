package com.chaoslab.catalog;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Alvo do watcher {@code rest-controller} do Chaos Monkey: cada chamada aqui pode ser atacada. */
@RestController
@RequestMapping("/products")
public class ProductController {

    private final PricingService pricingService;

    public ProductController(PricingService pricingService) {
        this.pricingService = pricingService;
    }

    @GetMapping("/{id}")
    public Product product(@PathVariable long id) {
        return pricingService.priceOf(id);
    }

    @GetMapping
    public List<Product> products() {
        return pricingService.catalog();
    }
}
