package com.chaoslab.lab;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import com.chaoslab.lab.cost.CapacitySettings;
import com.chaoslab.lab.cost.PricingProfile;
import com.chaoslab.lab.target.Assaults;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param orderManagementUrl   actuator do order-service, se estiver em outra porta (padrão: orderUrl)
 * @param catalogManagementUrl actuator do catalog-service, se estiver em outra porta (padrão: catalogUrl)
 * @param printReport     também escreve o relatório no log — na nuvem, é onde ele fica visível
 * @param modes           caminhos do order-service a comparar: {@code naive} e/ou {@code resilient}
 * @param only            se preenchido, roda só os cenários com estes nomes
 * @param failOnSloBreach termina com código 1 se alguma execução {@code resilient} violar o SLO
 *                        (útil para usar o laboratório como portão de CI)
 */
@ConfigurationProperties("lab")
public record LabProperties(
        @DefaultValue("http://localhost:8080") URI orderUrl,
        @DefaultValue("http://localhost:8081") URI catalogUrl,
        URI orderManagementUrl,
        URI catalogManagementUrl,
        @DefaultValue("reports") Path reportDir,
        @DefaultValue("false") boolean printReport,
        @DefaultValue("false") boolean failOnSloBreach,
        @DefaultValue({"naive", "resilient"}) List<String> modes,
        List<String> only,
        @DefaultValue Load load,
        @DefaultValue Slo slo,
        List<Scenario> scenarios,
        @DefaultValue Cost cost) {

    public LabProperties {
        orderManagementUrl = orderManagementUrl == null ? orderUrl : orderManagementUrl;
        catalogManagementUrl = catalogManagementUrl == null ? catalogUrl : catalogManagementUrl;
        for (String mode : modes) {
            if (!mode.equals("naive") && !mode.equals("resilient")) {
                throw new IllegalArgumentException("lab.modes aceita naive e resilient, não '" + mode + "'");
            }
        }
        only = only == null ? List.of() : only;
        scenarios = scenarios == null ? List.of() : scenarios;
    }

    /**
     * Carga de modelo aberto: as requisições saem no ritmo fixo de {@code rps}, mesmo que o
     * sistema esteja lento — como usuários reais, que não esperam a requisição anterior terminar.
     *
     * @param initialWarmup carga sem falhas antes do primeiro cenário, para o JIT compilar o código
     *                      quente; sem isso a primeira execução mede compilação, não o serviço
     */
    public record Load(
            @DefaultValue("40") int rps,
            @DefaultValue("20s") Duration duration,
            @DefaultValue("5s") Duration warmup,
            @DefaultValue("15s") Duration initialWarmup,
            @DefaultValue("10s") Duration requestTimeout,
            @DefaultValue("50") int productCount) {
    }

    public record Slo(
            @DefaultValue("0.99") double availability,
            @DefaultValue("800ms") Duration p95) {
    }

    public enum Target {
        CATALOG, ORDER
    }

    /**
     * @param assaults ataques do Chaos Monkey; vazio significa execução sem falhas (linha de base)
     */
    public record Scenario(
            String name,
            String description,
            @DefaultValue("catalog") Target target,
            Assaults assaults) {
    }

    public record Cost(
            @DefaultValue CapacitySettings capacity,
            List<PricingProfile> providers) {

        public Cost {
            providers = providers == null ? List.of() : providers;
        }
    }
}
