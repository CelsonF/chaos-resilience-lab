package com.chaoslab.lab.cost;

import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tabela de preço de uma plataforma de containers.
 *
 * @param perMillionRequestsUsd cobrança por requisição de entrada (Azure Container Apps cobra)
 * @param fixedMonthlyUsd       custos que não escalam com réplicas, como o load balancer
 */
public record PricingProfile(
        String name,
        double vcpuHourUsd,
        double gbHourUsd,
        @DefaultValue("0") double perMillionRequestsUsd,
        @DefaultValue("0") double fixedMonthlyUsd,
        String notes) {
}
