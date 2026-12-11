package com.chaoslab.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * Sobe um catálogo falso controlável e compara o caminho ingênuo com o resiliente diante de
 * falha, lentidão e queda prolongada.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResilienceBehaviourTest {

    enum Mode { HEALTHY, FAILING, SLOW }

    static final HttpServer catalog;
    static volatile Mode mode = Mode.HEALTHY;
    static final AtomicInteger catalogHits = new AtomicInteger();

    static {
        try {
            catalog = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        catalog.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        catalog.createContext("/products/", ResilienceBehaviourTest::serveProduct);
        catalog.start();
    }

    @DynamicPropertySource
    static void catalogUrl(DynamicPropertyRegistry registry) {
        registry.add("catalog.base-url", () -> "http://localhost:" + catalog.getAddress().getPort());
    }

    @AfterAll
    static void stopCatalog() {
        catalog.stop(0);
    }

    @LocalServerPort
    int port;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    RestClient http;

    @BeforeEach
    void reset() {
        mode = Mode.HEALTHY;
        catalogHits.set(0);
        circuitBreaker().reset();
        http = RestClient.create("http://localhost:" + port);
    }

    @Test
    void bothPathsServeLivePricesWhenCatalogIsHealthy() {
        assertThat(get("/api/naive/quotes/1?quantity=2")).isEqualTo(new Result(200, "live"));
        assertThat(get("/api/resilient/quotes/1?quantity=2")).isEqualTo(new Result(200, "live"));
    }

    @Test
    void resilientPathRetriesThenFallsBackToLastKnownPrice() {
        assertThat(get("/api/resilient/quotes/2").status()).isEqualTo(200);
        mode = Mode.FAILING;
        catalogHits.set(0);

        assertThat(get("/api/resilient/quotes/2")).isEqualTo(new Result(200, "stale-cache"));
        assertThat(catalogHits.get()).as("tentativas do retry").isEqualTo(3);

        assertThat(get("/api/naive/quotes/2").status()).isEqualTo(502);
    }

    @Test
    void resilientPathAnswers503WhenThereIsNoPriceToDegradeTo() {
        mode = Mode.FAILING;
        assertThat(get("/api/resilient/quotes/3").status()).isEqualTo(503);
    }

    @Test
    void circuitBreakerOpensAndStopsCallingTheCatalog() {
        assertThat(get("/api/resilient/quotes/4").status()).isEqualTo(200);
        mode = Mode.FAILING;
        for (int i = 0; i < 8; i++) {
            get("/api/resilient/quotes/4");
        }
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        int hitsWhenOpen = catalogHits.get();
        assertThat(get("/api/resilient/quotes/4")).isEqualTo(new Result(200, "stale-cache"));
        assertThat(catalogHits.get()).as("circuito aberto não chama o catálogo").isEqualTo(hitsWhenOpen);
    }

    @Test
    void timeoutBoundsLatencyWhileNaivePathWaitsForTheSlowCatalog() {
        assertThat(get("/api/resilient/quotes/5").status()).isEqualTo(200);
        mode = Mode.SLOW;

        long start = System.nanoTime();
        assertThat(get("/api/resilient/quotes/5")).isEqualTo(new Result(200, "stale-cache"));
        assertThat(elapsedSince(start)).isLessThan(Duration.ofMillis(1500));

        start = System.nanoTime();
        assertThat(get("/api/naive/quotes/5").status()).isEqualTo(200);
        assertThat(elapsedSince(start)).isGreaterThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void unknownProductIsAClientErrorNotACatalogFailure() {
        assertThat(get("/api/resilient/quotes/404").status()).isEqualTo(404);
        assertThat(get("/api/naive/quotes/404").status()).isEqualTo(404);
        assertThat(catalogHits.get()).as("404 não gera retry").isEqualTo(2);
        assertThat(circuitBreaker().getMetrics().getNumberOfFailedCalls()).isZero();
    }

    private CircuitBreaker circuitBreaker() {
        return circuitBreakers.circuitBreaker("catalog");
    }

    private Result get(String path) {
        return http.get().uri(path).exchange((request, response) -> new Result(
                response.getStatusCode().value(), response.getHeaders().getFirst("X-Quote-Source")));
    }

    private static Duration elapsedSince(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    record Result(int status, String source) {
        Result(int status) {
            this(status, null);
        }
    }

    private static void serveProduct(HttpExchange exchange) throws IOException {
        catalogHits.incrementAndGet();
        String id = exchange.getRequestURI().getPath().substring("/products/".length());
        try (exchange) {
            if ("404".equals(id)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            switch (mode) {
                case FAILING -> {
                    exchange.sendResponseHeaders(500, -1);
                    return;
                }
                case SLOW -> sleep(Duration.ofSeconds(2));
                case HEALTHY -> { }
            }
            byte[] body = """
                    {"id":%s,"name":"Produto %s","price":10.50,"stock":7,"priceAsOf":"2026-12-11T12:00:00Z"}"""
                    .formatted(id, id).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
