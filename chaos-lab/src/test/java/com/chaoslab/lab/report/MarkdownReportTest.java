package com.chaoslab.lab.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.chaoslab.lab.LabProperties;
import com.chaoslab.lab.cost.CapacitySettings;
import com.chaoslab.lab.cost.CostModel;
import com.chaoslab.lab.cost.Demand;
import com.chaoslab.lab.cost.PricingProfile;
import com.chaoslab.lab.load.LatencySummary;
import com.chaoslab.lab.load.LoadResult;
import com.chaoslab.lab.load.Outcome;
import com.chaoslab.lab.target.ServiceUsage;
import org.junit.jupiter.api.Test;

class MarkdownReportTest {

    static final CapacitySettings CAPACITY = new CapacitySettings(200, 0.5, 1, 0.6, 2, 100, 730, 0.001);
    static final List<PricingProfile> PROVIDERS = List.of(
            new PricingProfile("AWS Fargate", 0.04048, 0.004445, 0, 16.43, "us-east-1."),
            new PricingProfile("Azure Container Apps", 0.0864, 0.0108, 0.40, 0, null));

    @Test
    void comparesNaiveAndResilientRunsOfTheSameScenario() {
        LabReport report = new LabReport(OffsetDateTime.parse("2026-12-11T15:00:00-03:00"), "Java 25",
                new LabProperties.Load(40, Duration.ofSeconds(20), Duration.ofSeconds(5), Duration.ofSeconds(15),
                        Duration.ofSeconds(10), 50),
                new LabProperties.Slo(0.99, Duration.ofMillis(800)), CAPACITY, PROVIDERS,
                List.of(run("naive", 600, 200, 0, 2900, 1.0, false), run("resilient", 790, 10, 30, 340, 1.3, true)));

        String md = MarkdownReport.render(report);

        assertThat(md)
                .contains("# Relatório de resiliência e custo")
                .contains("SLO: disponibilidade ≥ 99,0 % e p95 ≤ 800 ms.")
                .contains("| latencia | naive | 800 | 600 | 0 | 200 | 75,0 % |")
                .contains("| latencia | resilient | 800 | 760 | 30 | 10 | 98,8 % |")
                .contains("disponibilidade 75,0 % → 98,8 % (+23,8 p.p.); p95 2.900 ms → 340 ms")
                .contains("AWS Fargate US$/mês")
                .contains("**AWS Fargate**: US$ 0,04048 por vCPU-hora")
                .contains("US$ 0,40 por milhão de requisições");
    }

    private static RunReport run(String mode, long available, long failed, long degraded, double p95,
            double callsPerRequest, boolean sloMet) {
        long total = available + failed;
        LoadResult load = new LoadResult(mode, total, Map.of(
                Outcome.OK, available - degraded, Outcome.DEGRADED, degraded, Outcome.SERVER_ERROR, failed),
                new LatencySummary(p95 / 2, p95 / 3, p95, p95 * 1.1, p95 * 1.2), 40);
        var cost = new CostModel(CAPACITY, PROVIDERS).estimate(List.of(
                new Demand("order-service", 0.001, 1, p95 / 2000),
                new Demand("catalog-service", 0.002, callsPerRequest, 0.01)), load.availability());
        return new RunReport("latencia", "1 em 3 chamadas lentas", mode, load,
                new ServiceUsage("order-service", 0.8, 120, total, 30),
                new ServiceUsage("catalog-service", 1.6, 110, Math.round(total * callsPerRequest), 9),
                callsPerRequest, 40, 0, cost, sloMet);
    }
}
