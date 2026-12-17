package com.chaoslab.lab.target;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ataques por requisição do Chaos Monkey for Spring Boot, no formato do
 * {@code POST /actuator/chaosmonkey/assaults}.
 *
 * @param level 1 ataca toda chamada observada; N ataca em média 1 a cada N
 */
public record Assaults(
        Integer level,
        Boolean deterministic,
        Boolean latencyActive,
        Integer latencyRangeStart,
        Integer latencyRangeEnd,
        Boolean exceptionsActive) {

    public static Assaults none() {
        return new Assaults(null, null, false, null, null, false);
    }

    public boolean latency() {
        return Boolean.TRUE.equals(latencyActive);
    }

    /**
     * O endpoint só altera os campos enviados, então os ataques não citados vão explicitamente
     * como desligados: um cenário nunca herda ataques do anterior.
     */
    public Map<String, Object> requestBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        putIfPresent(body, "level", level);
        putIfPresent(body, "deterministic", deterministic);
        body.put("latencyActive", latency());
        putIfPresent(body, "latencyRangeStart", latencyRangeStart);
        putIfPresent(body, "latencyRangeEnd", latencyRangeEnd);
        body.put("exceptionsActive", Boolean.TRUE.equals(exceptionsActive));
        return body;
    }

    private static void putIfPresent(Map<String, Object> body, String key, Object value) {
        if (value != null) {
            body.put(key, value);
        }
    }
}
