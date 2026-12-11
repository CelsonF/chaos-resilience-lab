package com.chaoslab.lab.cost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;

class CostModelTest {

    static final CapacitySettings CAPACITY = new CapacitySettings(200, 0.5, 1, 0.6, 2, 100, 730, 0.001);
    static final PricingProfile AWS = new PricingProfile("AWS", 0.04048, 0.004445, 0, 16.43, null);
    static final PricingProfile AZURE = new PricingProfile("Azure", 0.0864, 0.0108, 0.40, 0, null);

    final CostModel model = new CostModel(CAPACITY, List.of(AWS, AZURE));

    @Test
    void cheapServiceStaysAtTheHighAvailabilityMinimum() {
        ServicePlan plan = model.plan(new Demand("svc", 0.0005, 1, 0.010));

        assertThat(plan.vcpuNeeded()).isCloseTo(0.1, within(1e-9));
        assertThat(plan.replicasForCpu()).isEqualTo(1);
        assertThat(plan.replicasForConcurrency()).isEqualTo(1);
        assertThat(plan.replicas()).isEqualTo(2);
    }

    @Test
    void cpuHungryServiceScalesByCpu() {
        // 200 req/s × 5 ms = 1 vCPU; cada réplica entrega 0,5 × 60 % = 0,3 vCPU → 4 réplicas.
        ServicePlan plan = model.plan(new Demand("svc", 0.005, 1, 0.010));

        assertThat(plan.replicasForCpu()).isEqualTo(4);
        assertThat(plan.replicas()).isEqualTo(4);
    }

    @Test
    void slowServiceScalesByConcurrency() {
        // Lei de Little: 200 req/s × 1,3 chamadas × 2 s = 520 em voo → 6 réplicas de 100.
        ServicePlan plan = model.plan(new Demand("svc", 0.0005, 1.3, 2.0));

        assertThat(plan.inFlight()).isCloseTo(520, within(1e-9));
        assertThat(plan.replicasForConcurrency()).isEqualTo(6);
        assertThat(plan.replicas()).isEqualTo(6);
    }

    @Test
    void pricesEachProviderAndChargesFailuresToUsefulResponses() {
        CostEstimate estimate = model.estimate(List.of(
                new Demand("order-service", 0.0005, 1, 0.01),
                new Demand("catalog-service", 0.0005, 1, 0.01)), 0.5);

        assertThat(estimate.totalReplicas()).isEqualTo(4);

        double replicaHourAws = 0.5 * 0.04048 + 1 * 0.004445;
        ProviderCost aws = estimate.providers().get(0);
        assertThat(aws.computeMonthlyUsd()).isCloseTo(4 * replicaHourAws * 730, within(1e-6));
        assertThat(aws.totalMonthlyUsd()).isCloseTo(aws.computeMonthlyUsd() + 16.43, within(1e-6));

        double requestsPerMonth = 200 * 3600 * 730.0;
        ProviderCost azure = estimate.providers().get(1);
        assertThat(azure.requestsMonthlyUsd()).isCloseTo(requestsPerMonth / 1e6 * 0.40, within(1e-6));
        assertThat(azure.usdPerMillionSuccessful())
                .isCloseTo(azure.totalMonthlyUsd() / (requestsPerMonth * 0.5 / 1e6), within(1e-6));

        assertThat(estimate.failedRequestsPerHour()).isCloseTo(360_000, within(1e-6));
        assertThat(estimate.failureCostPerHourUsd()).isCloseTo(360, within(1e-6));
    }

    @Test
    void costPerUsefulResponseIsUndefinedWhenNothingSucceeds() {
        CostEstimate estimate = model.estimate(List.of(new Demand("svc", 0.0005, 1, 0.01)), 0);

        assertThat(estimate.providers()).allSatisfy(p -> assertThat(p.usdPerMillionSuccessful()).isNull());
    }
}
