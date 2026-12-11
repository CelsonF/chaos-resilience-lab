package com.chaoslab.lab.report;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import com.chaoslab.lab.cost.PricingProfile;
import com.chaoslab.lab.cost.ProviderCost;
import com.chaoslab.lab.cost.ServicePlan;
import com.chaoslab.lab.load.Outcome;

/** Relatório legível do laboratório, em português. */
public final class MarkdownReport {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private MarkdownReport() {
    }

    public static String render(LabReport report) {
        StringBuilder md = new StringBuilder();
        md.append("# Relatório de resiliência e custo\n\n");
        md.append("Gerado em ").append(WHEN.format(report.generatedAt())).append(" — ")
                .append(report.environment()).append(".\n\n");
        md.append(fmt("Carga: %d req/s durante %d s por execução (aquecimento de %d s sem falhas), timeout do cliente %d s. ",
                report.load().rps(), report.load().duration().toSeconds(), report.load().warmup().toSeconds(),
                report.load().requestTimeout().toSeconds()));
        md.append(fmt("SLO: disponibilidade ≥ %s e p95 ≤ %d ms.%n%n",
                percent(report.slo().availability()), report.slo().p95().toMillis()));

        resilienceTable(md, report.runs());
        costTable(md, report);
        findings(md, report.runs());
        assumptions(md, report);
        return md.toString();
    }

    private static void resilienceTable(StringBuilder md, List<RunReport> runs) {
        md.append("## Resiliência\n\n");
        md.append("Respostas degradadas vieram do cache com o último preço conhecido; contam como disponíveis.\n\n");
        md.append("| Cenário | Modo | Requisições | Ao vivo | Degradadas | Falhas | Disponibilidade | p50 | p95 | p99 | Chamadas ao catálogo por req. | Com retry | Barradas pelo circuito | SLO |\n");
        md.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:---:|\n");
        for (RunReport run : runs) {
            var load = run.load();
            md.append(fmt("| %s | %s | %d | %d | %d | %d | %s | %s | %s | %s | %s | %d | %d | %s |%n",
                    run.scenario(), run.mode(), load.requests(), load.count(Outcome.OK),
                    load.count(Outcome.DEGRADED), load.failed(), percent(load.availability()),
                    ms(load.latency().p50Ms()), ms(load.latency().p95Ms()), ms(load.latency().p99Ms()),
                    decimal(run.catalogCallsPerRequest(), 2), run.retriedCalls(), run.circuitBreakerRejections(),
                    run.sloMet() ? "✅" : "❌"));
        }
        md.append('\n');
    }

    private static void costTable(StringBuilder md, LabReport report) {
        var capacity = report.capacity();
        md.append("## Custo de infraestrutura projetado\n\n");
        md.append(fmt("Projeção para %d req/s com réplicas de %s vCPU e %s GB, CPU alvo de %s e no mínimo %d réplicas por serviço. ",
                capacity.targetRps(), decimal(capacity.taskVcpu(), 2), decimal(capacity.taskMemoryGb(), 1),
                percent(capacity.targetCpuUtilization()), capacity.minReplicas()));
        md.append(fmt("Falhas custam US$ %s cada (premissa de negócio).%n%n", decimal(capacity.failureCostUsd(), 4)));

        List<String> providers = report.providers().stream().map(PricingProfile::name).toList();
        md.append("| Cenário | Modo | CPU ms/req pedidos | CPU ms/req catálogo | Memória média pedidos / catálogo | Réplicas pedidos | Réplicas catálogo |");
        providers.forEach(p -> md.append(' ').append(p).append(" US$/mês |"));
        providers.forEach(p -> md.append(' ').append(p).append(" US$ por 1 mi respostas úteis |"));
        md.append(" Falhas por hora | Custo das falhas US$/h |\n");
        md.append("|---|---|---:|---:|---:|---:|---:|").append("---:|".repeat(providers.size() * 2)).append("---:|---:|\n");
        for (RunReport run : report.runs()) {
            ServicePlan order = plan(run, "order-service");
            ServicePlan catalog = plan(run, "catalog-service");
            md.append(fmt("| %s | %s | %s | %s | %s / %s MB | %d | %d |", run.scenario(), run.mode(),
                    decimal(order.cpuMsPerEdgeRequest(), 2), decimal(catalog.cpuMsPerEdgeRequest(), 2),
                    decimal(run.order().avgMemoryMb(), 0), decimal(run.catalog().avgMemoryMb(), 0),
                    order.replicas(), catalog.replicas()));
            run.cost().providers().forEach(p -> md.append(' ').append(money(p.totalMonthlyUsd())).append(" |"));
            run.cost().providers().forEach(p -> md.append(' ')
                    .append(p.usdPerMillionSuccessful() == null ? "—" : money(p.usdPerMillionSuccessful()))
                    .append(" |"));
            md.append(fmt(" %s | %s |%n", decimal(run.cost().failedRequestsPerHour(), 0),
                    money(run.cost().failureCostPerHourUsd())));
        }
        md.append("\nCPU por requisição varia alguns décimos de milissegundo entre execuções (JIT, GC, a própria máquina). ")
                .append("Diferença de uma réplica entre modos pode ser só ruído: para decidir, aumente `lab.load.duration` e `lab.load.rps`.\n\n");
    }

    private static void findings(StringBuilder md, List<RunReport> runs) {
        var byScenario = runs.stream().collect(Collectors.groupingBy(RunReport::scenario,
                java.util.LinkedHashMap::new, Collectors.toList()));
        StringBuilder lines = new StringBuilder();
        byScenario.forEach((scenario, scenarioRuns) -> {
            Optional<RunReport> naive = scenarioRuns.stream().filter(r -> r.mode().equals("naive")).findFirst();
            Optional<RunReport> resilient = scenarioRuns.stream().filter(r -> r.mode().equals("resilient")).findFirst();
            if (naive.isEmpty() || resilient.isEmpty()) {
                return;
            }
            RunReport before = naive.get();
            RunReport after = resilient.get();
            lines.append(fmt("- **%s** (%s): disponibilidade %s → %s (%s p.p.); p95 %s → %s; chamadas ao catálogo por requisição %s → %s",
                    scenario, before.description(),
                    percent(before.load().availability()), percent(after.load().availability()),
                    signed((after.load().availability() - before.load().availability()) * 100),
                    ms(before.load().latency().p95Ms()), ms(after.load().latency().p95Ms()),
                    decimal(before.catalogCallsPerRequest(), 2), decimal(after.catalogCallsPerRequest(), 2)));
            for (int i = 0; i < after.cost().providers().size(); i++) {
                ProviderCost b = before.cost().providers().get(i);
                ProviderCost a = after.cost().providers().get(i);
                lines.append(fmt("; %s US$ %s → US$ %s/mês", a.provider(), money(b.totalMonthlyUsd()),
                        money(a.totalMonthlyUsd())));
            }
            lines.append(fmt("; custo das falhas US$ %s → US$ %s por hora.%n",
                    money(before.cost().failureCostPerHourUsd()), money(after.cost().failureCostPerHourUsd())));
        });
        if (!lines.isEmpty()) {
            md.append("## Leitura: ingênuo → resiliente\n\n").append(lines).append('\n');
        }
    }

    private static void assumptions(StringBuilder md, LabReport report) {
        md.append("## Premissas de preço\n\n");
        for (PricingProfile p : report.providers()) {
            md.append(fmt("- **%s**: US$ %s por vCPU-hora, US$ %s por GB-hora", p.name(),
                    decimal(p.vcpuHourUsd(), 5), decimal(p.gbHourUsd(), 6)));
            if (p.perMillionRequestsUsd() > 0) {
                md.append(fmt(", US$ %s por milhão de requisições", decimal(p.perMillionRequestsUsd(), 2)));
            }
            if (p.fixedMonthlyUsd() > 0) {
                md.append(fmt(", US$ %s/mês fixos", money(p.fixedMonthlyUsd())));
            }
            md.append('.');
            if (p.notes() != null && !p.notes().isBlank()) {
                md.append(' ').append(p.notes().strip());
            }
            md.append('\n');
        }
        md.append("\nCPU e memória foram medidas nesta máquina; numa nuvem os números mudam. Rode o laboratório no ambiente-alvo para calibrar.\n");
    }

    private static ServicePlan plan(RunReport run, String service) {
        return run.cost().services().stream()
                .filter(s -> Objects.equals(s.service(), service))
                .findFirst()
                .orElseThrow();
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(PT_BR, pattern, args);
    }

    static String percent(double fraction) {
        return fmt("%.1f %%", fraction * 100);
    }

    static String ms(double millis) {
        return fmt("%,.0f ms", millis);
    }

    static String money(double usd) {
        return fmt("%,.2f", usd);
    }

    static String decimal(double value, int places) {
        return fmt("%,." + places + "f", value);
    }

    static String signed(double value) {
        return fmt("%+.1f", value);
    }
}
