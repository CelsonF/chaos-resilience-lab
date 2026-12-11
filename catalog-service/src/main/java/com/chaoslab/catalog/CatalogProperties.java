package com.chaoslab.catalog;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param productCount        quantos produtos o repositório em memória cria na partida
 * @param pricingWorkIterations rodadas de SHA-256 por consulta, para o serviço gastar CPU como um
 *                            serviço real gasta com regra de negócio e serialização (0 desliga)
 */
@ConfigurationProperties("catalog")
public record CatalogProperties(
        @DefaultValue("50") int productCount,
        @DefaultValue("2000") int pricingWorkIterations) {
}
