package com.chaoslab.lab.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

class LatencySummaryTest {

    @Test
    void nearestRankPercentiles() {
        long[] micros = LongStream.rangeClosed(1, 100).map(ms -> ms * 1000).toArray();

        LatencySummary summary = LatencySummary.ofMicros(micros);

        assertThat(summary.p50Ms()).isEqualTo(50);
        assertThat(summary.p95Ms()).isEqualTo(95);
        assertThat(summary.p99Ms()).isEqualTo(99);
        assertThat(summary.maxMs()).isEqualTo(100);
        assertThat(summary.meanMs()).isEqualTo(50.5);
    }

    @Test
    void emptyRunHasZeroLatency() {
        assertThat(LatencySummary.ofMicros(new long[0])).isEqualTo(new LatencySummary(0, 0, 0, 0, 0));
    }
}
