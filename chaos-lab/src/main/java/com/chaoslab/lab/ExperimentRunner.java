package com.chaoslab.lab;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import com.chaoslab.lab.cost.CostEstimate;
import com.chaoslab.lab.cost.CostModel;
import com.chaoslab.lab.cost.Demand;
import com.chaoslab.lab.load.LoadGenerator;
import com.chaoslab.lab.load.LoadResult;
import com.chaoslab.lab.report.LabReport;
import com.chaoslab.lab.report.MarkdownReport;
import com.chaoslab.lab.report.RunReport;
import com.chaoslab.lab.target.Assaults;
import com.chaoslab.lab.target.ServiceClient;
import com.chaoslab.lab.target.ServiceUsage;
import com.chaoslab.lab.target.UsageProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Para cada cenário e cada modo: desliga o caos, aquece sem falhas, liga os ataques do Chaos
 * Monkey, gera carga, mede o consumo dos dois serviços e projeta o custo.
 */
@Component
@ConditionalOnBooleanProperty(name = "lab.run-on-startup", matchIfMissing = true)
class ExperimentRunner implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger(ExperimentRunner.class);
    private static final String CIRCUIT_BREAKER = "catalog";
    private static final String CATALOG_URI = "/products/{id}";
    private static final String ORDER_URI = "/api/{mode}/quotes/{productId}";

    private final LabProperties lab;
    private final ServiceClient order;
    private final ServiceClient catalog;
    private final CostModel costModel;
    private final JsonMapper json;
    private int exitCode;

    ExperimentRunner(LabProperties lab, RestClient.Builder http, JsonMapper json) {
        this.lab = lab;
        this.order = new ServiceClient("order-service", lab.orderManagementUrl(), http);
        this.catalog = new ServiceClient("catalog-service", lab.catalogManagementUrl(), http);
        this.costModel = new CostModel(lab.cost().capacity(), lab.cost().providers());
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<LabProperties.Scenario> scenarios = lab.scenarios().stream()
                .filter(s -> lab.only().isEmpty() || lab.only().contains(s.name()))
                .toList();
        if (scenarios.isEmpty()) {
            throw new IllegalStateException("Nenhum cenário selecionado. Confira lab.scenarios e lab.only.");
        }
        order.awaitHealthy(Duration.ofSeconds(60));
        catalog.awaitHealthy(Duration.ofSeconds(60));

        List<RunReport> runs = new ArrayList<>();
        try (LoadGenerator load = new LoadGenerator()) {
            warmUp(load);
            for (LabProperties.Scenario scenario : scenarios) {
                for (String mode : lab.modes()) {
                    runs.add(runOne(load, scenario, mode));
                }
            }
        } finally {
            calmDown();
        }

        LabReport report = new LabReport(OffsetDateTime.now(), environment(), lab.load(), lab.slo(),
                lab.cost().capacity(), lab.cost().providers(), runs);
        Path dir = write(report);
        log.info("Relatório: {}", dir.resolve("relatorio.md").toAbsolutePath());
        if (lab.printReport()) {
            log.info("\n{}", MarkdownReport.render(report));
        }

        boolean breached = runs.stream().anyMatch(r -> r.mode().equals("resilient") && !r.sloMet());
        if (lab.failOnSloBreach() && breached) {
            log.error("O modo resilient violou o SLO em pelo menos um cenário.");
            exitCode = 1;
        }
    }

    private void warmUp(LoadGenerator load) {
        LabProperties.Load settings = lab.load();
        if (settings.initialWarmup().isZero()) {
            return;
        }
        log.info("Aquecendo os serviços por {} s em cada modo, sem falhas", settings.initialWarmup().toSeconds());
        calmDown();
        for (String mode : lab.modes()) {
            load.run(lab.orderUrl(), mode, "/api/" + mode + "/quotes/%d", settings.rps(), settings.initialWarmup(),
                    settings.requestTimeout(), settings.productCount());
        }
    }

    private RunReport runOne(LoadGenerator load, LabProperties.Scenario scenario, String mode) {
        log.info("▶ {} / {}", scenario.name(), mode);
        LabProperties.Load settings = lab.load();
        String endpoint = "/api/" + mode + "/quotes/%d";

        calmDown();
        order.closeCircuitBreaker(CIRCUIT_BREAKER);
        load.run(lab.orderUrl(), mode, endpoint, settings.rps(), settings.warmup(), settings.requestTimeout(),
                settings.productCount());

        Assaults assaults = scenario.assaults();
        ServiceClient target = scenario.target() == LabProperties.Target.ORDER ? order : catalog;
        if (assaults != null) {
            target.configureChaos(assaults);
            target.enableChaos();
        }

        double retriedBefore = retriedCalls();
        double rejectedBefore = rejectedCalls();
        UsageProbe orderProbe = new UsageProbe(order, ORDER_URI);
        UsageProbe catalogProbe = new UsageProbe(catalog, CATALOG_URI);
        orderProbe.start();
        catalogProbe.start();

        LoadResult result = load.run(lab.orderUrl(), mode, endpoint, settings.rps(), settings.duration(),
                settings.requestTimeout(), settings.productCount());

        if (assaults != null && assaults.latency() && assaults.latencyRangeEnd() != null) {
            // Chamadas que o pedido abandonou por timeout ainda estão dormindo no catálogo.
            sleep(Duration.ofMillis(assaults.latencyRangeEnd()));
        }
        ServiceUsage orderUsage = orderProbe.stop();
        ServiceUsage catalogUsage = catalogProbe.stop();
        calmDown();

        double callsPerRequest = (double) catalogUsage.httpRequests() / result.requests();
        CostEstimate cost = costModel.estimate(List.of(
                new Demand(orderUsage.service(), orderUsage.cpuSeconds() / result.requests(), 1,
                        result.latency().meanMs() / 1000),
                new Demand(catalogUsage.service(), catalogUsage.cpuSeconds() / result.requests(), callsPerRequest,
                        catalogUsage.meanServerLatencyMs() / 1000)),
                result.availability());
        boolean sloMet = result.availability() >= lab.slo().availability()
                && result.latency().p95Ms() <= lab.slo().p95().toMillis();

        log.info("  disponibilidade {}%, p95 {} ms, {} chamadas ao catálogo por requisição, SLO {}",
                String.format("%.1f", result.availability() * 100), Math.round(result.latency().p95Ms()),
                String.format("%.2f", callsPerRequest), sloMet ? "ok" : "violado");

        return new RunReport(scenario.name(), scenario.description(), mode, result, orderUsage, catalogUsage,
                callsPerRequest, Math.round(retriedCalls() - retriedBefore),
                Math.round(rejectedCalls() - rejectedBefore), cost, sloMet);
    }

    private void calmDown() {
        for (ServiceClient service : List.of(order, catalog)) {
            service.disableChaos();
            service.configureChaos(Assaults.none());
        }
    }

    private double retriedCalls() {
        String name = "name:" + CIRCUIT_BREAKER;
        return order.metric("resilience4j.retry.calls", "COUNT", name, "kind:successful_with_retry")
                + order.metric("resilience4j.retry.calls", "COUNT", name, "kind:failed_with_retry");
    }

    private double rejectedCalls() {
        return order.metric("resilience4j.circuitbreaker.not.permitted.calls", "COUNT", "name:" + CIRCUIT_BREAKER);
    }

    private Path write(LabReport report) throws IOException {
        Path dir = lab.reportDir().resolve(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(report.generatedAt()));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("relatorio.md"), MarkdownReport.render(report));
        Files.writeString(dir.resolve("resultado.json"),
                json.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build().writeValueAsString(report));
        return dir;
    }

    private static String environment() {
        return "Java %s, %d CPUs, %s %s".formatted(Runtime.version(), Runtime.getRuntime().availableProcessors(),
                System.getProperty("os.name"), System.getProperty("os.arch"));
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
