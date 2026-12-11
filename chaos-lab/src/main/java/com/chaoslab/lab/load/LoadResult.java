package com.chaoslab.lab.load;

import java.util.Map;

public record LoadResult(
        String mode,
        long requests,
        Map<Outcome, Long> outcomes,
        LatencySummary latency,
        double achievedRps) {

    public long count(Outcome outcome) {
        return outcomes.getOrDefault(outcome, 0L);
    }

    public long available() {
        return count(Outcome.OK) + count(Outcome.DEGRADED);
    }

    public long failed() {
        return requests - available();
    }

    public double availability() {
        return requests == 0 ? 0 : (double) available() / requests;
    }
}
