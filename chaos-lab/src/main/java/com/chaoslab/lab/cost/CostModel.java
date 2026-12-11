package com.chaoslab.lab.cost;

import java.util.List;

/**
 * Projeta o custo mensal de rodar o sistema no tráfego-alvo, se ele se comportasse como no
 * experimento.
 *
 * <p>Para cada serviço, o número de réplicas é o maior entre três limites:
 * <ul>
 *   <li>CPU: CPU por requisição medida × tráfego-alvo ÷ (vCPU da réplica × uso alvo);</li>
 *   <li>concorrência: requisições simultâneas pela lei de Little (taxa × latência) ÷ limite por
 *       réplica — serviço lento segura conexões e threads, e isso também custa réplicas;</li>
 *   <li>o mínimo de réplicas para alta disponibilidade.</li>
 * </ul>
 * O custo por milhão de respostas úteis divide o total pelo que de fato funcionou: falhar também
 * encarece cada resposta boa.
 */
public final class CostModel {

    private static final double SECONDS_PER_HOUR = 3600;

    private final CapacitySettings capacity;
    private final List<PricingProfile> pricing;

    public CostModel(CapacitySettings capacity, List<PricingProfile> pricing) {
        this.capacity = capacity;
        this.pricing = List.copyOf(pricing);
    }

    public CostEstimate estimate(List<Demand> demands, double availability) {
        List<ServicePlan> plans = demands.stream().map(this::plan).toList();
        int replicas = plans.stream().mapToInt(ServicePlan::replicas).sum();
        double edgeRequestsPerMonth = capacity.targetRps() * SECONDS_PER_HOUR * capacity.hoursPerMonth();
        double successfulMillions = edgeRequestsPerMonth * availability / 1e6;

        List<ProviderCost> providers = pricing.stream().map(price -> {
            double replicaHour = capacity.taskVcpu() * price.vcpuHourUsd()
                    + capacity.taskMemoryGb() * price.gbHourUsd();
            double compute = replicas * replicaHour * capacity.hoursPerMonth();
            double requests = edgeRequestsPerMonth / 1e6 * price.perMillionRequestsUsd();
            double total = compute + requests + price.fixedMonthlyUsd();
            return new ProviderCost(price.name(), compute, requests, price.fixedMonthlyUsd(), total,
                    successfulMillions > 0 ? total / successfulMillions : null);
        }).toList();

        double failedPerHour = capacity.targetRps() * SECONDS_PER_HOUR * (1 - availability);
        return new CostEstimate(plans, providers, failedPerHour, failedPerHour * capacity.failureCostUsd());
    }

    ServicePlan plan(Demand demand) {
        double vcpuNeeded = demand.cpuSecondsPerEdgeRequest() * capacity.targetRps();
        double inFlight = capacity.targetRps() * demand.callsPerEdgeRequest() * demand.meanLatencySeconds();
        int forCpu = (int) Math.ceil(vcpuNeeded / (capacity.taskVcpu() * capacity.targetCpuUtilization()));
        int forConcurrency = (int) Math.ceil(inFlight / capacity.maxInFlightPerReplica());
        int replicas = Math.max(capacity.minReplicas(), Math.max(forCpu, forConcurrency));
        return new ServicePlan(demand.service(), demand.cpuSecondsPerEdgeRequest() * 1000, vcpuNeeded,
                inFlight, forCpu, forConcurrency, replicas);
    }
}
