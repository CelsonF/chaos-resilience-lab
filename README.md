# chaos-resilience-lab

[![CI](https://github.com/CelsonF/chaos-resilience-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/CelsonF/chaos-resilience-lab/actions/workflows/ci.yml)

Laboratório de engenharia do caos com Spring Boot. Ele responde a duas perguntas sobre o mesmo sistema:

1. **Ele aguenta?** O [Chaos Monkey for Spring Boot](https://github.com/codecentric/chaos-monkey-spring-boot)
   injeta latência e exceções, e o laboratório mede disponibilidade e latência com e sem os padrões de
   resiliência do [Resilience4j](https://resilience4j.readme.io/).
2. **Quanto custa?** Com a CPU, a memória e a concorrência medidas, o laboratório projeta quantas réplicas o
   sistema precisa no tráfego de produção e quanto isso custa na **AWS Fargate** e no **Azure Container Apps**.

```mermaid
flowchart LR
  lab[chaos-lab<br/>carga, medição e custo] -->|"GET /api/{naive|resilient}/quotes/{id}"| order[order-service :8080]
  order -->|GET /products/id| catalog[catalog-service :8081]
  lab -.->|/actuator/chaosmonkey: liga ataques| catalog
  lab -.->|/actuator/metrics: CPU, memória, requisições| order
  lab -.-> catalog
```

| Módulo | Papel |
|---|---|
| `catalog-service` | Catálogo de produtos e preços. É o alvo principal do Chaos Monkey (watcher `rest-controller`). |
| `order-service` | Cotação de pedidos. Chama o catálogo por dois caminhos: `/api/naive/...`, sem proteção, e `/api/resilient/...`, com Resilience4j. |
| `chaos-lab` | Executor dos experimentos: liga os ataques, gera carga, mede os dois serviços e escreve o relatório. |

Stack: Java 25, Spring Boot 4.0, Chaos Monkey for Spring Boot 4.0, Resilience4j 2.4, Micrometer.

## Como rodar

Precisa de Java 25 ou mais novo. O Maven vem pelo wrapper (`./mvnw`).

```bash
scripts/run-lab.sh
```

O script compila, sobe os dois serviços, roda todos os cenários nos dois modos (cerca de 6 minutos) e derruba
os serviços no fim. O relatório sai em `reports/<data-hora>/relatorio.md`, com os números brutos em
`resultado.json` ao lado.

Qualquer propriedade do laboratório pode ser trocada na linha de comando:

```bash
scripts/run-lab.sh --lab.only=latencia,queda-do-catalogo --lab.load.rps=80 --lab.load.duration=60s
```

### Comparar configurações de resiliência

Qualquer propriedade dos serviços pode ser trocada por variável de ambiente, sem recompilar. Para medir duas
configurações de retry no mesmo cenário:

```bash
SKIP_BUILD=true RESILIENCE4J_RETRY_INSTANCES_CATALOG_MAXATTEMPTS=2 \
  scripts/run-lab.sh --lab.modes=resilient --lab.only=latencia --lab.report-dir=reports/retry-2x
SKIP_BUILD=true CATALOG_RESILIENT_READTIMEOUT=150ms \
  scripts/run-lab.sh --lab.modes=resilient --lab.only=latencia --lab.report-dir=reports/timeout-150
```

### Atacar na mão

Com os serviços no ar (`./mvnw -pl catalog-service spring-boot:run` e `./mvnw -pl order-service spring-boot:run`):

```bash
# 1 em cada 3 chamadas ao catálogo passa a demorar de 1 a 3 s
curl -X POST localhost:8081/actuator/chaosmonkey/assaults -H 'Content-Type: application/json' \
  -d '{"level":3,"latencyActive":true,"latencyRangeStart":1000,"latencyRangeEnd":3000}'
curl -X POST localhost:8081/actuator/chaosmonkey/enable

curl -i localhost:8080/api/naive/quotes/7       # às vezes demora 3 s
curl -i localhost:8080/api/resilient/quotes/7   # fica abaixo de ~0,8 s; X-Quote-Source diz live ou stale-cache

curl -X POST localhost:8081/actuator/chaosmonkey/disable
curl localhost:8080/actuator/circuitbreakers    # estado do circuit breaker
```

## Os dois caminhos do order-service

| | `naive` | `resilient` |
|---|---|---|
| Timeout | nenhum | conexão 250 ms, leitura 200 ms |
| Retry | não | até 3 tentativas, backoff exponencial com jitter (50 ms → 100 ms) |
| Circuit breaker | não | abre com 50 % de falhas numa janela de 10 s (mínimo 20 chamadas); fica aberto 5 s |
| Bulkhead | não | até 25 chamadas simultâneas ao catálogo |
| Fallback | não | último preço conhecido (resposta *degradada*); 503 se nunca viu o produto |

A configuração está em `order-service/src/main/resources/application.yml`. O fallback fica só no `@Retry`,
a camada mais externa. Se ficasse no `@CircuitBreaker`, ele engoliria a exceção antes do retry vê-la.

## Cenários

Definidos em `chaos-lab/src/main/resources/application.yml`. Cada cenário roda nos dois modos, sempre com
aquecimento sem falhas antes. O `level` do Chaos Monkey diz a frequência: 1 ataca toda chamada, N ataca em
média uma a cada N.

| Cenário | Ataque no catálogo |
|---|---|
| `linha-de-base` | nenhum |
| `latencia` | 1 em 3 chamadas demora de 1 a 3 s |
| `excecoes` | 1 em 4 chamadas responde 500 |
| `tempestade` | 1 em 2 chamadas atacadas, com latência de 0,8 a 2,5 s ou erro 500 |
| `queda-do-catalogo` | toda chamada responde 500 |

Para criar outro, acrescente um item em `lab.scenarios` com os campos de ataque do Chaos Monkey
(`level`, `latency-active`, `latency-range-start`, `latency-range-end`, `exceptions-active`, `deterministic`).
Com `target: order`, o ataque vai para o próprio `order-service`.

## O que o relatório mede

**Resiliência**, do ponto de vista de quem chama:

- respostas ao vivo, degradadas (do cache) e falhas; disponibilidade = (ao vivo + degradadas) ÷ total;
- latência p50, p95 e p99. A carga sai em ritmo fixo (modelo aberto), e a latência conta a partir do instante
  em que a requisição deveria ter saído, sem esconder atrasos;
- chamadas ao catálogo por requisição: acima de 1 é amplificação por retry, abaixo de 1 é o circuito poupando
  o catálogo;
- se cada execução cumpriu o SLO (padrão: disponibilidade ≥ 99 % e p95 ≤ 800 ms).

**Custo**, projetado para o tráfego de produção (`lab.cost.capacity`, padrão 200 req/s):

- CPU por requisição de cada serviço, pela diferença do tempo de CPU da JVM (`chaoslab.process.cpu.time`);
- réplicas por serviço = o maior entre a necessidade de CPU (com 60 % de uso alvo), a concorrência pela lei de
  Little (taxa × latência ÷ 100 requisições simultâneas por réplica) e o mínimo de 2 para alta disponibilidade;
- custo mensal em cada provedor, com os preços on-demand de dezembro de 2026, e custo por milhão de respostas
  úteis. Falhar também encarece cada resposta boa;
- falhas por hora e quanto elas custam, com um valor por falha que você define (`failure-cost-usd`).

O custo vem de medições nesta máquina. Numa nuvem os números mudam: rode o laboratório lá para calibrar.

## Resultado de exemplo

Uma execução completa (Java 25, 10 CPUs, 40 req/s, 20 s por execução) está em
[docs/exemplo-relatorio.md](docs/exemplo-relatorio.md). O que ela mostra:

- Sem proteção, cada falha do catálogo chega ao cliente: 76,6 % de disponibilidade quando 1 em 4 chamadas
  falha, 0 % na queda total e p95 de 2,6 s quando 1 em 3 chamadas fica lenta.
- Com Resilience4j, todos os cenários ficaram em 100 % de disponibilidade e dentro do SLO. Na queda total,
  todas as respostas saíram degradadas do cache, e o circuito aberto reduziu as chamadas ao catálogo para 0,29
  por requisição.
- A resiliência tem preço: os retries mandam ao catálogo 1,31 chamada por requisição com 25 % de erro e 1,39
  com latência. É esse o tráfego para o qual o catálogo precisa ser dimensionado. Em troca, deixam de existir
  até US$ 180 por hora em falhas na tempestade e US$ 720 por hora na queda total.
- Nas execuções locais, o custo projetado entre os dois modos oscilou em uma réplica (~US$ 18 por mês na AWS)
  para um lado ou para o outro. É ruído de medição de CPU. Para decidir por custo, rode mais tempo ou na nuvem.
- A 200 req/s, o Azure Container Apps no plano de consumo sai quase 4× mais caro que o Fargate (US$ 368–447
  contra US$ 89–125 por mês). A vCPU-hora ativa custa o dobro, e a cobrança por requisição soma ~US$ 210 por mês.
  Compare com o plano Dedicated antes de decidir.

### Calibrações que o laboratório encontrou

1. **Circuit breaker com janela de 20 chamadas** abria por acaso com 25–33 % de falha, porque cada retry conta,
   e servia mais da metade das respostas do cache no cenário de latência. A janela de 10 s resolveu.
2. **3 tentativas com timeout de 300 ms** deixaram o p95 do cenário de latência em 804 ms, 4 ms acima do SLO.
   O laboratório comparou duas saídas:

   | Cenário latência | 2 tentativas × 300 ms | 3 tentativas × 200 ms |
   |---|---:|---:|
   | p95 | 667 ms | 599 ms |
   | Respostas do cache | 10,2 % | 3,6 % |
   | Chamadas ao catálogo por requisição | 1,34 | 1,44 |

   A segunda virou o padrão: preços mais frescos e menor latência por ~7 % mais chamadas ao catálogo.

## Testes

```bash
./mvnw test
```

- `catalog-service`: liga o Chaos Monkey pelo actuator e confere que exceções viram 500 e a latência atrasa a
  resposta.
- `order-service`: contra um catálogo falso, confere retry (3 tentativas), fallback para o último preço, 503
  sem cache, abertura do circuito, timeout limitando a latência e 404 que não abre o circuito.
- `chaos-lab`: modelo de custo, percentis, gerador de carga e relatório.

## Integração contínua

O GitHub Actions roda os testes, constrói as três imagens e executa o experimento de caos em todo pull
request. O job falha se o modo `resilient` violar o SLO. O relatório aparece no resumo do job. Detalhes e
próximos passos para o time de operações estão em [docs/ci.md](docs/ci.md).

## Nuvem

- [Deploy na AWS com ECS Fargate](docs/deploy-aws.md)
- [Deploy na Azure com Container Apps](docs/deploy-azure.md)

O `Dockerfile` gera a imagem de qualquer módulo (`--build-arg MODULE=...`). Na nuvem, o actuator vai para a
porta interna 9090 (`MANAGEMENT_SERVER_PORT`), porque o endpoint do Chaos Monkey não pode ficar público.

## Limites conhecidos

- O Chaos Monkey guarda a configuração em memória, em cada instância. Experimente com uma réplica por serviço;
  a projeção diz quantas a produção precisa.
- Os ataques de memória, CPU e *kill* do Chaos Monkey funcionam pelo actuator, mas ainda não estão nos cenários
  do laboratório.
- O Chaos Monkey 4.0.0 precisa do `spring-boot-starter-restclient` no classpath, senão a aplicação nem sobe.
  Por isso o `catalog-service` depende dele mesmo sem fazer chamadas HTTP.
