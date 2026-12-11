package com.chaoslab.lab.load;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

/**
 * Gerador de carga de taxa de chegada constante (modelo aberto). A latência é medida a partir do
 * instante em que a requisição <em>deveria</em> ter saído, o que evita a "omissão coordenada": se o
 * gerador atrasar porque o sistema está lento, esse atraso entra na conta em vez de sumir.
 */
public class LoadGenerator implements AutoCloseable {

    static final String SOURCE_HEADER = "X-Quote-Source";

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2))
            .executor(executor)
            .build();

    /**
     * @param endpoint caminho com {@code %d} no lugar do id do produto
     */
    public LoadResult run(URI baseUrl, String mode, String endpoint, int rps, Duration duration,
            Duration requestTimeout, int productCount) {
        long periodNanos = TimeUnit.SECONDS.toNanos(1) / rps;
        int total = (int) (duration.toNanos() / periodNanos);
        long[] latencyMicros = new long[total];
        Outcome[] outcomes = new Outcome[total];
        List<CompletableFuture<Void>> pending = new ArrayList<>(total);
        Random products = new Random(42);

        long start = System.nanoTime();
        for (int i = 0; i < total; i++) {
            long intendedStart = start + i * periodNanos;
            parkUntil(intendedStart);
            int index = i;
            HttpRequest request = HttpRequest.newBuilder(
                            baseUrl.resolve(endpoint.formatted(1 + products.nextInt(productCount))))
                    .timeout(requestTimeout)
                    .GET()
                    .build();
            pending.add(client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .handle((response, error) -> {
                        latencyMicros[index] = (System.nanoTime() - intendedStart) / 1_000;
                        outcomes[index] = classify(response, error);
                        return null;
                    }));
        }
        awaitAll(pending, requestTimeout.plusSeconds(5));
        double elapsedSeconds = (System.nanoTime() - start) / 1e9;

        Map<Outcome, Long> counts = new EnumMap<>(Outcome.class);
        for (Outcome outcome : outcomes) {
            counts.merge(outcome == null ? Outcome.TIMEOUT : outcome, 1L, Long::sum);
        }
        return new LoadResult(mode, total, counts, LatencySummary.ofMicros(latencyMicros), total / elapsedSeconds);
    }

    static Outcome classify(HttpResponse<?> response, Throwable error) {
        if (error != null) {
            Throwable cause = error instanceof CompletionException && error.getCause() != null
                    ? error.getCause()
                    : error;
            if (cause instanceof HttpTimeoutException) {
                return Outcome.TIMEOUT;
            }
            return cause instanceof IOException ? Outcome.CONNECTION_ERROR : Outcome.SERVER_ERROR;
        }
        int status = response.statusCode();
        if (status >= 500) {
            return Outcome.SERVER_ERROR;
        }
        if (status >= 400) {
            return Outcome.CLIENT_ERROR;
        }
        boolean stale = response.headers().firstValue(SOURCE_HEADER).filter("stale-cache"::equals).isPresent();
        return stale ? Outcome.DEGRADED : Outcome.OK;
    }

    private static void parkUntil(long deadlineNanos) {
        long remaining;
        while ((remaining = deadlineNanos - System.nanoTime()) > 0) {
            LockSupport.parkNanos(remaining);
        }
    }

    private static void awaitAll(List<CompletableFuture<Void>> pending, Duration timeout) {
        try {
            CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new))
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // As que não voltaram contam como timeout.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        client.close();
        executor.close();
    }
}
