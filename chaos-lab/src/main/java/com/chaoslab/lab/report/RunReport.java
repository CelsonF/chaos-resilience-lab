package com.chaoslab.lab.report;

import com.chaoslab.lab.cost.CostEstimate;
import com.chaoslab.lab.load.LoadResult;
import com.chaoslab.lab.target.ServiceUsage;

/**
 * Resultado de um cenário em um modo.
 *
 * @param catalogCallsPerRequest chamadas que chegaram ao catálogo por requisição de borda
 * @param retriedCalls           chamadas ao catálogo que precisaram de nova tentativa
 * @param circuitBreakerRejections chamadas que o circuito aberto barrou sem tocar no catálogo
 */
public record RunReport(
        String scenario,
        String description,
        String mode,
        LoadResult load,
        ServiceUsage order,
        ServiceUsage catalog,
        double catalogCallsPerRequest,
        long retriedCalls,
        long circuitBreakerRejections,
        CostEstimate cost,
        boolean sloMet) {
}
