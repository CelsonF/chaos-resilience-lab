package com.chaoslab.lab.cost;

/**
 * @param replicasForCpu         réplicas para a CPU ficar no uso alvo
 * @param replicasForConcurrency réplicas para segurar as requisições simultâneas (lei de Little)
 */
public record ServicePlan(
        String service,
        double cpuMsPerEdgeRequest,
        double vcpuNeeded,
        double inFlight,
        int replicasForCpu,
        int replicasForConcurrency,
        int replicas) {
}
