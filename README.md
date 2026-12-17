# chaos-resilience-lab

[![CI](https://github.com/CelsonF/chaos-resilience-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/CelsonF/chaos-resilience-lab/actions/workflows/ci.yml)
![Java 25](https://img.shields.io/badge/Java-25-blue)
![Spring Boot 4.0](https://img.shields.io/badge/Spring%20Boot-4.0-6DB33F)
![Chaos Monkey 4.0](https://img.shields.io/badge/Chaos%20Monkey-4.0-orange)
![Resilience4j 2.4](https://img.shields.io/badge/Resilience4j-2.4-informational)

A chaos engineering lab for Spring Boot. It answers two questions about the same system, in one report:

1. **Does it hold?** [Chaos Monkey for Spring Boot](https://github.com/codecentric/chaos-monkey-spring-boot)
   injects latency and exceptions. The lab measures availability and latency with and without
   [Resilience4j](https://resilience4j.readme.io/) resilience patterns.
2. **What does it cost?** From the CPU, memory and concurrency it measured, the lab projects how many replicas
   production needs and what they cost on **AWS Fargate** and **Azure Container Apps**.

```mermaid
flowchart LR
  subgraph lab["chaos-lab"]
    load["load generator"]
    ctl["chaos controller"]
    cost["usage probe + cost model"]
  end
  load -- "quotes, naive and resilient path" --> order["order-service<br/>Resilience4j"]
  order -- "products" --> catalog["catalog-service<br/>Chaos Monkey target"]
  ctl -. "turn faults on and off" .-> catalog
  cost -. "CPU, memory, requests" .-> order & catalog
  lab ==> report[["report:<br/>SLO verdict + US$/month"]]
```

## Quick start

Needs Java 25+. Maven comes with the wrapper.

```bash
git clone https://github.com/CelsonF/chaos-resilience-lab.git
cd chaos-resilience-lab
scripts/run-lab.sh
```

In about 6 minutes the script builds everything, starts both services, runs five fault scenarios against
both paths and writes `reports/<timestamp>/relatorio.md`. A real one:
[docs/exemplo-relatorio.md](docs/exemplo-relatorio.md).

## What one run showed

| Scenario (fault on the catalog) | Without protection | With Resilience4j |
|---|---|---|
| 1 call in 3 takes 1–3 s | p95 **2.6 s** | p95 **576 ms**, 2.9% from cache |
| 1 call in 4 returns 500 | **76.6%** available | **100%**, 1.31 catalog calls per request |
| Catalog completely down | **0%** available | **100%** from cache, circuit open |
| Projected cost at 200 req/s | US$ 89–125/month on AWS, US$ 368–447 on Azure (consumption plan) | |

The lab also caught two bad settings on the way: a circuit breaker that opened by chance and a retry budget
that broke the p95 target by 4 ms. [docs/usage.md](docs/usage.md#compare-two-resilience-configurations) shows
how it compared the fixes.

## Documentation

| Guide | For |
|---|---|
| [Architecture](docs/architecture.md) | Components, request flows, resilience layers, experiment lifecycle, cost model, cloud diagrams. |
| [Using the lab](docs/usage.md) | Options, scenarios, comparing configurations, attacking by hand, reading the report. |
| [Adding Chaos Monkey to your service](docs/implementing-chaos-monkey.md) | Dependencies, activation, watchers, actuator API, pitfalls, pairing with Resilience4j, tests. |
| [Best practices on AWS and Azure](docs/best-practices-cloud.md) | Rollout path, security guardrails, stop conditions, observability, cost control, service mapping. |
| [Deploy on AWS (ECS Fargate)](docs/deploy-aws.md) | Commands, step by step (Portuguese). |
| [Deploy on Azure (Container Apps)](docs/deploy-azure.md) | Commands, step by step (Portuguese). |
| [CI and next steps for operations](docs/ci.md) | The GitHub Actions workflow and the hand-off list (Portuguese). |

## How it works

```mermaid
sequenceDiagram
  participant L as chaos-lab
  participant O as order-service
  participant K as catalog-service
  L->>O: warm up without faults
  L->>K: POST /actuator/chaosmonkey/assaults + enable
  L->>O: fixed-rate load on /api/naive or /api/resilient
  O->>K: calls, some slowed down or failed by Chaos Monkey
  L->>O: read CPU, memory, retries, circuit state
  L->>K: read CPU, memory, requests
  L->>K: POST /actuator/chaosmonkey/disable
  Note over L: SLO verdict, amplification,<br/>replicas and US$/month per cloud
```

The **order-service** exposes the same quote operation twice, so both paths face exactly the same fault:

| | `/api/naive/...` | `/api/resilient/...` |
|---|---|---|
| Timeout | none | 250 ms connect, 200 ms read |
| Retry | no | 3 attempts, exponential backoff with jitter |
| Circuit breaker | no | opens at 50% failures in a 10 s window, for 5 s |
| Bulkhead | no | 25 concurrent calls |
| Fallback | no | last known price (degraded), 503 if never seen |

Scenarios live in YAML ([`chaos-lab/src/main/resources/application.yml`](chaos-lab/src/main/resources/application.yml)):

| Scenario | Fault on the catalog |
|---|---|
| `linha-de-base` | none |
| `latencia` | 1 call in 3 takes 1–3 s |
| `excecoes` | 1 call in 4 returns 500 |
| `tempestade` | 1 call in 2 attacked: 0.8–2.5 s latency or 500 |
| `queda-do-catalogo` | every call returns 500 |

## Project layout

```text
chaos-resilience-lab/
├── catalog-service/        Spring Boot service attacked by Chaos Monkey
├── order-service/          Spring Boot service with naive and Resilience4j paths
├── chaos-lab/              experiment runner: load, chaos control, metrics, cost model, report
├── scripts/run-lab.sh      build, start, run, stop
├── deploy/aws/             ECS task definitions (templates)
├── deploy/azure/           Container Apps definitions (templates)
├── docs/                   guides and diagrams
├── Dockerfile              one image per module: --build-arg MODULE=...
└── .github/workflows/      CI: tests, images, chaos gate
```

## Continuous integration

Every pull request runs the tests, builds the three images and runs the chaos experiment. The job fails if
the resilient path breaks the SLO, and the report shows up in the job summary. See [docs/ci.md](docs/ci.md).

## Known limits

- Chaos Monkey keeps its settings in memory, per instance. Experiment with one replica per service; the cost
  projection says how many production needs.
- CPU per request varies between local runs (JIT, GC, the machine). A one-replica swing is noise. Run longer,
  or in the target cloud, before deciding on cost.
- Memory, CPU and kill assaults work through the actuator but are not in the lab's scenarios yet.
- The cloud guides were written for this project but not executed against a real account.

## Stack

Java 25 · Spring Boot 4.0 · Chaos Monkey for Spring Boot 4.0.0 · Resilience4j 2.4 · Micrometer · Maven ·
GitHub Actions
