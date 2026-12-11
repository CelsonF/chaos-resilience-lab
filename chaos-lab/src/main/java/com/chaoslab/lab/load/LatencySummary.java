package com.chaoslab.lab.load;

import java.util.Arrays;

/** Percentis pelo método nearest-rank, em milissegundos. */
public record LatencySummary(double meanMs, double p50Ms, double p95Ms, double p99Ms, double maxMs) {

    public static LatencySummary ofMicros(long[] latenciesMicros) {
        if (latenciesMicros.length == 0) {
            return new LatencySummary(0, 0, 0, 0, 0);
        }
        long[] sorted = latenciesMicros.clone();
        Arrays.sort(sorted);
        return new LatencySummary(
                Arrays.stream(sorted).average().orElse(0) / 1000,
                percentile(sorted, 0.50),
                percentile(sorted, 0.95),
                percentile(sorted, 0.99),
                sorted[sorted.length - 1] / 1000.0);
    }

    static double percentile(long[] sorted, double quantile) {
        int rank = (int) Math.ceil(quantile * sorted.length);
        return sorted[Math.max(0, rank - 1)] / 1000.0;
    }
}
