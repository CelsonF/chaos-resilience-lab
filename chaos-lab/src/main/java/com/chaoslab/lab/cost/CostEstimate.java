package com.chaoslab.lab.cost;

import java.util.List;

public record CostEstimate(
        List<ServicePlan> services,
        List<ProviderCost> providers,
        double failedRequestsPerHour,
        double failureCostPerHourUsd) {

    public int totalReplicas() {
        return services.stream().mapToInt(ServicePlan::replicas).sum();
    }
}
