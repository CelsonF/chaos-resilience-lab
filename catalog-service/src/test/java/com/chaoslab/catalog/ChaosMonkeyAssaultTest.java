package com.chaoslab.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Exercita o mesmo caminho que o chaos-lab usa: liga e configura os ataques do Chaos Monkey pelo
 * actuator e confere o efeito nas respostas da API.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "catalog.pricing-work-iterations=10")
class ChaosMonkeyAssaultTest {

    @LocalServerPort
    int port;

    RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
    }

    @AfterEach
    void calmDown() {
        post("/actuator/chaosmonkey/disable", null);
        post("/actuator/chaosmonkey/assaults", Map.of(
                "level", 3, "latencyActive", false, "exceptionsActive", false));
    }

    @Test
    void servesProductsWhileChaosMonkeyIsDisabled() {
        assertThat(status("/products/1")).isEqualTo(200);
        assertThat(status("/products/999")).isEqualTo(404);
    }

    @Test
    void exceptionAssaultTurnsResponsesIntoServerErrors() {
        post("/actuator/chaosmonkey/assaults", Map.of("level", 1, "exceptionsActive", true));
        post("/actuator/chaosmonkey/enable", null);

        assertThat(status("/products/1")).isEqualTo(500);

        post("/actuator/chaosmonkey/disable", null);
        assertThat(status("/products/1")).isEqualTo(200);
    }

    @Test
    void latencyAssaultDelaysResponses() {
        post("/actuator/chaosmonkey/assaults", Map.of(
                "level", 1, "latencyActive", true, "latencyRangeStart", 300, "latencyRangeEnd", 300));
        post("/actuator/chaosmonkey/enable", null);

        long start = System.nanoTime();
        assertThat(status("/products/2")).isEqualTo(200);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(300));
    }

    @Test
    void exposesProcessCpuTimeForTheCostModel() {
        String body = http.get().uri("/actuator/metrics/chaoslab.process.cpu.time").retrieve().body(String.class);
        assertThat(body).contains("\"baseUnit\":\"seconds\"");
    }

    private int status(String path) {
        return http.get().uri(path).exchange((request, response) -> response.getStatusCode().value());
    }

    private void post(String path, Object body) {
        var spec = http.post().uri(path).contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            spec.body(body);
        }
        int status = spec.exchange((request, response) -> response.getStatusCode().value());
        assertThat(status).as("POST %s", path).isEqualTo(200);
    }
}
