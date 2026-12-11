package com.chaoslab.order.quote;

import com.chaoslab.order.catalog.CatalogGateway;
import com.chaoslab.order.catalog.NaiveCatalogGateway;
import com.chaoslab.order.catalog.ResilientCatalogGateway;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mesma operação exposta duas vezes, para comparar sob o mesmo ataque do Chaos Monkey:
 * {@code /api/naive/...} sem proteção e {@code /api/resilient/...} com Resilience4j.
 * O cabeçalho {@value #SOURCE_HEADER} diz se o preço veio ao vivo ou do cache.
 */
@RestController
@RequestMapping("/api")
public class QuoteController {

    public static final String SOURCE_HEADER = "X-Quote-Source";

    private final QuoteService quoteService;
    private final CatalogGateway naiveCatalog;
    private final CatalogGateway resilientCatalog;

    public QuoteController(QuoteService quoteService, NaiveCatalogGateway naiveCatalog,
            ResilientCatalogGateway resilientCatalog) {
        this.quoteService = quoteService;
        this.naiveCatalog = naiveCatalog;
        this.resilientCatalog = resilientCatalog;
    }

    @GetMapping("/naive/quotes/{productId}")
    public ResponseEntity<Quote> naiveQuote(@PathVariable long productId,
            @RequestParam(defaultValue = "1") int quantity) {
        return respond(quoteService.quote(naiveCatalog, productId, quantity));
    }

    @GetMapping("/resilient/quotes/{productId}")
    public ResponseEntity<Quote> resilientQuote(@PathVariable long productId,
            @RequestParam(defaultValue = "1") int quantity) {
        return respond(quoteService.quote(resilientCatalog, productId, quantity));
    }

    private ResponseEntity<Quote> respond(QuoteService.QuotedProduct quoted) {
        return ResponseEntity.ok()
                .header(SOURCE_HEADER, quoted.source().header())
                .body(quoted.quote());
    }
}
