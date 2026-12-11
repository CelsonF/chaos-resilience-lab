package com.chaoslab.lab.cost;

/**
 * @param usdPerMillionSuccessful custo total dividido pelas respostas úteis; nulo se nada deu certo
 */
public record ProviderCost(
        String provider,
        double computeMonthlyUsd,
        double requestsMonthlyUsd,
        double fixedMonthlyUsd,
        double totalMonthlyUsd,
        Double usdPerMillionSuccessful) {
}
