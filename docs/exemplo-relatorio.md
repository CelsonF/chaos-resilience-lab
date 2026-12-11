# Relatório de resiliência e custo

Gerado em 11/12/2026 16:03 — Java 25.0.4+7-LTS, 10 CPUs, Mac OS X aarch64.

Carga: 40 req/s durante 20 s por execução (aquecimento de 5 s sem falhas), timeout do cliente 10 s. SLO: disponibilidade ≥ 99,0 % e p95 ≤ 800 ms.

## Resiliência

Respostas degradadas vieram do cache com o último preço conhecido; contam como disponíveis.

| Cenário | Modo | Requisições | Ao vivo | Degradadas | Falhas | Disponibilidade | p50 | p95 | p99 | Chamadas ao catálogo por req. | Com retry | Barradas pelo circuito | SLO |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|:---:|
| linha-de-base | naive | 800 | 800 | 0 | 0 | 100,0 % | 7 ms | 9 ms | 10 ms | 1,00 | 0 | 0 | ✅ |
| linha-de-base | resilient | 800 | 800 | 0 | 0 | 100,0 % | 7 ms | 10 ms | 10 ms | 1,00 | 0 | 0 | ✅ |
| latencia | naive | 800 | 800 | 0 | 0 | 100,0 % | 8 ms | 2.636 ms | 2.907 ms | 1,00 | 0 | 0 | ❌ |
| latencia | resilient | 800 | 777 | 23 | 0 | 100,0 % | 8 ms | 576 ms | 778 ms | 1,39 | 243 | 0 | ✅ |
| excecoes | naive | 800 | 613 | 0 | 187 | 76,6 % | 7 ms | 10 ms | 11 ms | 1,00 | 0 | 0 | ❌ |
| excecoes | resilient | 800 | 788 | 12 | 0 | 100,0 % | 7 ms | 129 ms | 210 ms | 1,31 | 201 | 0 | ✅ |
| tempestade | naive | 800 | 600 | 0 | 200 | 75,0 % | 7 ms | 2.170 ms | 2.410 ms | 1,00 | 0 | 0 | ❌ |
| tempestade | resilient | 800 | 540 | 260 | 0 | 100,0 % | 7 ms | 543 ms | 717 ms | 1,29 | 283 | 195 | ✅ |
| queda-do-catalogo | naive | 800 | 0 | 0 | 800 | 0,0 % | 6 ms | 8 ms | 9 ms | 1,00 | 0 | 0 | ❌ |
| queda-do-catalogo | resilient | 800 | 0 | 800 | 0 | 100,0 % | 5 ms | 167 ms | 207 ms | 0,29 | 62 | 738 | ✅ |

## Custo de infraestrutura projetado

Projeção para 200 req/s com réplicas de 0,50 vCPU e 1,0 GB, CPU alvo de 60,0 % e no mínimo 2 réplicas por serviço. Falhas custam US$ 0,0010 cada (premissa de negócio).

| Cenário | Modo | CPU ms/req pedidos | CPU ms/req catálogo | Memória média pedidos / catálogo | Réplicas pedidos | Réplicas catálogo | AWS Fargate US$/mês | Azure Container Apps US$/mês | AWS Fargate US$ por 1 mi respostas úteis | Azure Container Apps US$ por 1 mi respostas úteis | Falhas por hora | Custo das falhas US$/h |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| linha-de-base | naive | 3,61 | 2,21 | 223 / 160 MB | 3 | 2 | 106,53 | 407,34 | 0,20 | 0,78 | 0 | 0,00 |
| linha-de-base | resilient | 3,88 | 1,89 | 181 / 172 MB | 3 | 2 | 106,53 | 407,34 | 0,20 | 0,78 | 0 | 0,00 |
| latencia | naive | 2,52 | 2,01 | 178 / 169 MB | 2 | 2 | 88,51 | 367,92 | 0,17 | 0,70 | 0 | 0,00 |
| latencia | resilient | 4,05 | 2,90 | 198 / 163 MB | 3 | 2 | 106,53 | 407,34 | 0,20 | 0,78 | 0 | 0,00 |
| excecoes | naive | 3,08 | 3,19 | 203 / 178 MB | 3 | 3 | 124,55 | 446,76 | 0,31 | 1,11 | 168.300 | 168,30 |
| excecoes | resilient | 3,34 | 2,60 | 188 / 175 MB | 3 | 2 | 106,53 | 407,34 | 0,20 | 0,78 | 0 | 0,00 |
| tempestade | naive | 2,42 | 1,72 | 196 / 178 MB | 2 | 2 | 88,51 | 367,92 | 0,22 | 0,93 | 180.000 | 180,00 |
| tempestade | resilient | 2,84 | 1,54 | 197 / 175 MB | 2 | 2 | 88,51 | 367,92 | 0,17 | 0,70 | 0 | 0,00 |
| queda-do-catalogo | naive | 2,03 | 1,93 | 208 / 183 MB | 2 | 2 | 88,51 | 367,92 | — | — | 720.000 | 720,00 |
| queda-do-catalogo | resilient | 1,31 | 0,43 | 172 / 137 MB | 2 | 2 | 88,51 | 367,92 | 0,17 | 0,70 | 0 | 0,00 |

CPU por requisição varia alguns décimos de milissegundo entre execuções (JIT, GC, a própria máquina). Diferença de uma réplica entre modos pode ser só ruído: para decidir, aumente `lab.load.duration` e `lab.load.rps`.

## Leitura: ingênuo → resiliente

- **linha-de-base** (sem falhas injetadas): disponibilidade 100,0 % → 100,0 % (+0,0 p.p.); p95 9 ms → 10 ms; chamadas ao catálogo por requisição 1,00 → 1,00; AWS Fargate US$ 106,53 → US$ 106,53/mês; Azure Container Apps US$ 407,34 → US$ 407,34/mês; custo das falhas US$ 0,00 → US$ 0,00 por hora.
- **latencia** (1 em 3 chamadas ao catálogo demora de 1 a 3 s): disponibilidade 100,0 % → 100,0 % (+0,0 p.p.); p95 2.636 ms → 576 ms; chamadas ao catálogo por requisição 1,00 → 1,39; AWS Fargate US$ 88,51 → US$ 106,53/mês; Azure Container Apps US$ 367,92 → US$ 407,34/mês; custo das falhas US$ 0,00 → US$ 0,00 por hora.
- **excecoes** (1 em 4 chamadas ao catálogo responde 500): disponibilidade 76,6 % → 100,0 % (+23,4 p.p.); p95 10 ms → 129 ms; chamadas ao catálogo por requisição 1,00 → 1,31; AWS Fargate US$ 124,55 → US$ 106,53/mês; Azure Container Apps US$ 446,76 → US$ 407,34/mês; custo das falhas US$ 168,30 → US$ 0,00 por hora.
- **tempestade** (metade das chamadas ao catálogo atacadas, com latência de 0,8 a 2,5 s ou erro 500): disponibilidade 75,0 % → 100,0 % (+25,0 p.p.); p95 2.170 ms → 543 ms; chamadas ao catálogo por requisição 1,00 → 1,29; AWS Fargate US$ 88,51 → US$ 88,51/mês; Azure Container Apps US$ 367,92 → US$ 367,92/mês; custo das falhas US$ 180,00 → US$ 0,00 por hora.
- **queda-do-catalogo** (toda chamada ao catálogo falha): disponibilidade 0,0 % → 100,0 % (+100,0 p.p.); p95 8 ms → 167 ms; chamadas ao catálogo por requisição 1,00 → 0,29; AWS Fargate US$ 88,51 → US$ 88,51/mês; Azure Container Apps US$ 367,92 → US$ 367,92/mês; custo das falhas US$ 720,00 → US$ 0,00 por hora.

## Premissas de preço

- **AWS Fargate**: US$ 0,04048 por vCPU-hora, US$ 0,004445 por GB-hora, US$ 16,43/mês fixos. us-east-1, Linux/x86. Fixo = 1 Application Load Balancer (US$ 0,0225/h); LCUs, NAT Gateway, CloudWatch e transferência de dados não entram. Graviton (ARM) sai por US$ 0,03238/vCPU-h e US$ 0,00356/GB-h; Savings Plans e Spot reduzem mais.
- **Azure Container Apps**: US$ 0,08640 por vCPU-hora, US$ 0,010800 por GB-hora, US$ 0,40 por milhão de requisições. eastus, plano de consumo, tarifa ativa (US$ 0,000024/vCPU-s e US$ 0,000003/GiB-s). A cota gratuita mensal (180 mil vCPU-s, 360 mil GiB-s, 2 milhões de requisições) e a tarifa ociosa, mais barata, não entram. O plano Dedicated cobra US$ 0,057077/vCPU-h e US$ 0,004978/GiB-h mais US$ 0,10/h de gestão.

CPU e memória foram medidas nesta máquina; numa nuvem os números mudam. Rode o laboratório no ambiente-alvo para calibrar.
