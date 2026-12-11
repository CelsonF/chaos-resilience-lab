package com.chaoslab.lab.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoadGeneratorTest {

    HttpServer server;
    final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/api/", exchange -> {
            try (exchange) {
                int n = calls.incrementAndGet();
                if (n % 4 == 0) {
                    exchange.sendResponseHeaders(500, -1);
                } else if (n % 4 == 1) {
                    exchange.getResponseHeaders().add("X-Quote-Source", "stale-cache");
                    exchange.sendResponseHeaders(200, -1);
                } else if (n % 4 == 2) {
                    sleep(Duration.ofMillis(800));
                    exchange.sendResponseHeaders(200, -1);
                } else {
                    exchange.getResponseHeaders().add("X-Quote-Source", "live");
                    exchange.sendResponseHeaders(200, -1);
                }
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsAtTheConfiguredRateAndClassifiesEveryResponse() {
        URI baseUrl = URI.create("http://localhost:" + server.getAddress().getPort());
        LoadResult result;
        try (LoadGenerator load = new LoadGenerator()) {
            result = load.run(baseUrl, "test", "/api/test/quotes/%d", 40, Duration.ofSeconds(1),
                    Duration.ofMillis(300), 10);
        }

        assertThat(result.requests()).isEqualTo(40);
        assertThat(calls.get()).isEqualTo(40);
        assertThat(result.count(Outcome.DEGRADED)).isEqualTo(10);
        assertThat(result.count(Outcome.SERVER_ERROR)).isEqualTo(10);
        assertThat(result.count(Outcome.TIMEOUT)).isEqualTo(10);
        assertThat(result.count(Outcome.OK)).isEqualTo(10);
        assertThat(result.availability()).isEqualTo(0.5);
        assertThat(result.latency().maxMs()).isGreaterThanOrEqualTo(300);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
