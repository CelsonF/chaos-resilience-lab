package com.chaoslab.lab.target;

/**
 * Recursos que um serviço gastou durante uma execução.
 *
 * @param httpRequests          requisições atendidas na URI de negócio do serviço
 * @param meanServerLatencyMs   latência média dessas requisições medida pelo próprio serviço
 */
public record ServiceUsage(
        String service,
        double cpuSeconds,
        double avgMemoryMb,
        long httpRequests,
        double meanServerLatencyMs) {
}
