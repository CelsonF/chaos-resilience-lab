package com.chaoslab.lab.cost;

import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Premissas de capacidade para projetar o ambiente de produção a partir do que foi medido.
 *
 * @param targetRps               tráfego de produção que o ambiente precisa aguentar
 * @param taskVcpu                vCPU de cada réplica (tarefa Fargate / container do Container Apps)
 * @param taskMemoryGb            memória de cada réplica
 * @param targetCpuUtilization    uso de CPU alvo por réplica, deixando folga para picos
 * @param minReplicas             mínimo por serviço; 2 mantém o serviço de pé se uma zona cair
 * @param maxInFlightPerReplica   requisições simultâneas que uma réplica aguenta
 * @param failureCostUsd          quanto custa ao negócio cada requisição que falha (premissa)
 */
public record CapacitySettings(
        @DefaultValue("200") int targetRps,
        @DefaultValue("0.5") double taskVcpu,
        @DefaultValue("1") double taskMemoryGb,
        @DefaultValue("0.6") double targetCpuUtilization,
        @DefaultValue("2") int minReplicas,
        @DefaultValue("100") int maxInFlightPerReplica,
        @DefaultValue("730") double hoursPerMonth,
        @DefaultValue("0.001") double failureCostUsd) {
}
