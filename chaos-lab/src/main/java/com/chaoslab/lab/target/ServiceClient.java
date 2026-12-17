package com.chaoslab.lab.target;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** Fala com o actuator de um serviço: saúde, métricas, Chaos Monkey e circuit breakers. */
public class ServiceClient {

    private final String name;
    private final URI baseUrl;
    private final RestClient http;

    public ServiceClient(String name, URI baseUrl, RestClient.Builder builder) {
        this.name = name;
        this.baseUrl = baseUrl;
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.http = builder.clone().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public String name() {
        return name;
    }

    public URI baseUrl() {
        return baseUrl;
    }

    public void awaitHealthy(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            try {
                http.get().uri("/actuator/health").retrieve().toBodilessEntity();
                return;
            } catch (RestClientException e) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException(name + " não respondeu em " + baseUrl
                            + "/actuator/health. O serviço está rodando?", e);
                }
                sleep(Duration.ofMillis(500));
            }
        }
    }

    public void configureChaos(Assaults assaults) {
        http.post().uri("/actuator/chaosmonkey/assaults")
                .contentType(MediaType.APPLICATION_JSON)
                .body(assaults.requestBody())
                .retrieve()
                .toBodilessEntity();
    }

    public void enableChaos() {
        http.post().uri("/actuator/chaosmonkey/enable").retrieve().toBodilessEntity();
    }

    public void disableChaos() {
        http.post().uri("/actuator/chaosmonkey/disable").retrieve().toBodilessEntity();
    }

    public void closeCircuitBreaker(String circuitBreaker) {
        http.post().uri("/actuator/circuitbreakers/{name}", circuitBreaker)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("updateState", "CLOSE"))
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * Valor de uma estatística de {@code /actuator/metrics}. Métrica ainda não registrada (nenhum
     * evento aconteceu) conta como zero.
     */
    public double metric(String metric, String statistic, String... tags) {
        return readMetric(metric, tags)
                .flatMap(node -> statisticValue(node, statistic))
                .orElse(0.0);
    }

    private Optional<JsonNode> readMetric(String metric, String... tags) {
        return Optional.ofNullable(http.get()
                .uri(uri -> {
                    uri.path("/actuator/metrics/{metric}");
                    for (int i = 0; i < tags.length; i++) {
                        uri.queryParam("tag", "{tag" + i + "}");
                    }
                    Object[] values = new Object[tags.length + 1];
                    values[0] = metric;
                    System.arraycopy(tags, 0, values, 1, tags.length);
                    return uri.build(values);
                })
                .exchange((request, response) -> response.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                        ? null
                        : response.bodyTo(JsonNode.class)));
    }

    private static Optional<Double> statisticValue(JsonNode metric, String statistic) {
        for (JsonNode measurement : metric.path("measurements")) {
            if (statistic.equals(measurement.path("statistic").asString())) {
                return Optional.of(measurement.path("value").asDouble());
            }
        }
        return Optional.empty();
    }

    static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
