package com.chaoslab.lab.cost;

/**
 * Quanto um serviço exige por requisição que chega ao sistema (requisição de borda).
 *
 * @param cpuSecondsPerEdgeRequest CPU medida dividida pelas requisições de borda
 * @param callsPerEdgeRequest      chamadas que o serviço recebe por requisição de borda;
 *                                 acima de 1 é amplificação por retry
 * @param meanLatencySeconds       quanto tempo cada chamada ocupa o serviço
 */
public record Demand(
        String service,
        double cpuSecondsPerEdgeRequest,
        double callsPerEdgeRequest,
        double meanLatencySeconds) {
}
