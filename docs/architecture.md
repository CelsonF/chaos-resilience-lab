# Architecture

This page shows how the lab is built and how an experiment flows through it. Every diagram is Mermaid, so
GitHub renders it in place and you can edit it as text.

- [System context](#system-context)
- [Components](#components)
- [Request path: naive vs resilient](#request-path-naive-vs-resilient)
- [Resilience layers](#resilience-layers)
- [Circuit breaker states](#circuit-breaker-states)
- [Experiment lifecycle](#experiment-lifecycle)
- [Cost model](#cost-model)
- [Cloud deployment: AWS](#cloud-deployment-aws)
- [Cloud deployment: Azure](#cloud-deployment-azure)
- [CI pipeline](#ci-pipeline)

## System context

Two business services and one experiment runner. The runner plays two roles: a client that sends traffic,
and an operator that turns faults on and reads metrics.

```mermaid
flowchart LR
  subgraph lab["chaos-lab (experiment runner)"]
    load["Load generator<br/>constant arrival rate"]
    ctl["Chaos controller"]
    probe["Usage probe"]
    cost["Cost model"]
    report["Report writer"]
  end

  subgraph sut["System under test"]
    order["order-service :8080<br/>quotes"]
    catalog["catalog-service :8081<br/>products and prices"]
  end

  load -- "GET /api/naive|resilient/quotes/{id}" --> order
  order -- "GET /products/{id}" --> catalog
  ctl -. "POST /actuator/chaosmonkey/*" .-> catalog
  ctl -. "POST /actuator/circuitbreakers/catalog" .-> order
  probe -. "GET /actuator/metrics/*" .-> order
  probe -. "GET /actuator/metrics/*" .-> catalog
  load --> report
  probe --> cost --> report
  report --> out[("reports/&lt;timestamp&gt;/<br/>relatorio.md + resultado.json")]
```

## Components

```mermaid
flowchart TB
  subgraph catsvc["catalog-service"]
    pc["ProductController<br/>@RestController<br/>(watched by Chaos Monkey)"]
    ps["PricingService<br/>simulated CPU work"]
    pr["ProductRepository<br/>in memory"]
    cm1["Chaos Monkey<br/>latency and exception assaults"]
    pc --> ps --> pr
    cm1 -. "AOP around" .-> pc
  end

  subgraph ordsvc["order-service"]
    qc["QuoteController<br/>/api/naive and /api/resilient"]
    qs["QuoteService"]
    ng["NaiveCatalogGateway<br/>no protection"]
    rg["ResilientCatalogGateway<br/>@Retry @CircuitBreaker @Bulkhead"]
    cache[("last known prices")]
    hc1["CatalogHttpClient<br/>no timeout"]
    hc2["CatalogHttpClient<br/>250 ms connect, 200 ms read"]
    qc --> qs
    qs --> ng --> hc1
    qs --> rg --> hc2
    rg <--> cache
  end

  hc1 --> pc
  hc2 --> pc
```

| Module | Main classes | Responsibility |
|---|---|---|
| `catalog-service` | `ProductController`, `PricingService`, `ProcessCpuMetrics` | Serves prices. It spends some CPU per call so cost measurements mean something. Chaos Monkey watches its `@RestController`. |
| `order-service` | `QuoteController`, `NaiveCatalogGateway`, `ResilientCatalogGateway` | Same quote operation exposed twice, so both paths face exactly the same fault. |
| `chaos-lab` | `ExperimentRunner`, `LoadGenerator`, `UsageProbe`, `CostModel`, `MarkdownReport` | Runs scenarios, measures and writes the report. |

## Request path: naive vs resilient

The same fault on the catalog: one call in three takes 1–3 s.

```mermaid
sequenceDiagram
  autonumber
  participant C as Client
  participant O as order-service
  participant K as catalog-service
  participant M as Chaos Monkey

  Note over C,K: Naive path
  C->>O: GET /api/naive/quotes/7
  O->>K: GET /products/7 (no timeout)
  K->>M: controller call intercepted
  M-->>K: sleep 2.4 s
  K-->>O: 200 after 2.4 s
  O-->>C: 200 after 2.4 s (user waited)

  Note over C,K: Resilient path
  C->>O: GET /api/resilient/quotes/7
  O->>K: attempt 1 (200 ms read timeout)
  K->>M: intercepted, sleep 2.4 s
  O--xO: timeout after 200 ms
  O->>K: attempt 2 after ~50 ms backoff
  K-->>O: 200 in 5 ms
  O-->>C: 200 live price after ~260 ms
  Note over O: If every attempt fails, the fallback returns<br/>the last known price with X-Quote-Source: stale-cache
```

## Resilience layers

Resilience4j applies its Spring aspects in a fixed order. The fallback lives on the outermost layer
(`@Retry`). If it lived on `@CircuitBreaker`, it would swallow the exception before the retry saw it, and no
retry would ever happen.

```mermaid
flowchart LR
  call(["fetchProduct(id)"]) --> retry
  subgraph retry["@Retry: 3 attempts, exponential backoff with jitter, fallback"]
    subgraph cb["@CircuitBreaker: opens at 50% failures in a 10 s window"]
      subgraph bh["@Bulkhead: max 25 concurrent calls"]
        http["HTTP call<br/>250 ms connect, 200 ms read"]
      end
    end
  end
  retry -- "all attempts failed,<br/>circuit open or bulkhead full" --> fb{"price in cache?"}
  fb -- yes --> stale["200 stale-cache"]
  fb -- no --> u503["503"]
  http -- "404" --> nf["404, not a failure:<br/>no retry, circuit untouched"]
```

## Circuit breaker states

```mermaid
stateDiagram-v2
  [*] --> CLOSED
  CLOSED --> OPEN: failure rate ≥ 50%<br/>(min 20 calls in 10 s)
  OPEN --> HALF_OPEN: after 5 s
  HALF_OPEN --> CLOSED: 10 trial calls under threshold
  HALF_OPEN --> OPEN: trial calls still failing
  note right of OPEN
    Calls never reach the catalog.
    The fallback answers from the cache in milliseconds.
  end note
```

## Experiment lifecycle

For each scenario and each mode, the runner isolates the measurement from warmup and from the previous run.

```mermaid
sequenceDiagram
  autonumber
  participant L as chaos-lab
  participant O as order-service
  participant K as catalog-service

  L->>O: GET /actuator/health
  L->>K: GET /actuator/health
  L->>O: global warmup, 15 s per mode, no faults (JIT)
  loop each scenario × mode
    L->>K: POST /actuator/chaosmonkey/disable + reset assaults
    L->>O: POST /actuator/circuitbreakers/catalog {updateState: CLOSE}
    L->>O: 5 s warmup without faults (fills the price cache)
    L->>K: POST /actuator/chaosmonkey/assaults {scenario}
    L->>K: POST /actuator/chaosmonkey/enable
    L->>O: snapshot CPU time, request counters
    L->>K: snapshot CPU time, request counters
    par load at a fixed rate
      L->>O: N requests per second for the run duration
    and memory sampling
      L->>O: jvm.memory.used every second
      L->>K: jvm.memory.used every second
    end
    L->>O: snapshot again
    L->>K: snapshot again
    L->>K: POST /actuator/chaosmonkey/disable
    Note over L: availability, percentiles, amplification,<br/>CPU per request, cost projection, SLO verdict
  end
  Note over L: write relatorio.md and resultado.json
```

## Cost model

The lab projects production cost from what it measured. Each service gets the largest of three replica
counts.

```mermaid
flowchart TB
  m1["CPU seconds per edge request<br/>(chaoslab.process.cpu.time delta)"] --> cpu
  m2["Catalog calls per edge request<br/>(retry amplification)"] --> conc
  m3["Mean latency<br/>(client side and server side)"] --> conc
  t["Target traffic<br/>lab.cost.capacity.target-rps"] --> cpu & conc

  cpu["Replicas for CPU<br/>= vCPU needed ÷ (task vCPU × 60%)"] --> max
  conc["Replicas for concurrency (Little's law)<br/>= rps × calls × latency ÷ 100 per replica"] --> max
  ha["Minimum for availability<br/>= 2"] --> max
  max{{"replicas = max of the three"}} --> price

  subgraph price["Price per provider"]
    aws["AWS Fargate<br/>vCPU-h + GB-h + ALB"]
    az["Azure Container Apps<br/>vCPU-s + GiB-s + requests"]
  end
  price --> monthly["US$ per month"]
  monthly --> useful["US$ per million useful responses<br/>(failures make every good response pricier)"]
  f["Failed requests per hour × cost per failure"] --> fail["Failure cost per hour"]
```

## Cloud deployment: AWS

Step-by-step commands: [deploy-aws.md](deploy-aws.md) (Portuguese).

```mermaid
flowchart LR
  user((Internet)) -->|HTTP :80| alb
  subgraph vpc["VPC"]
    alb["Application Load Balancer<br/>sg-alb"]
    subgraph ecs["ECS cluster: chaoslab (Fargate)"]
      order["order-service task<br/>0.5 vCPU / 1 GB<br/>:8080 app, :9090 actuator"]
      catalog["catalog-service task<br/>0.5 vCPU / 1 GB<br/>:8081 app, :9090 actuator"]
      lab["chaos-lab task<br/>run-task, on demand"]
    end
    dns["Cloud Map<br/>chaoslab.local"]
  end
  alb -->|":8080 only"| order
  order -->|"catalog-service.chaoslab.local:8081"| catalog
  lab -->|load| order
  lab -.->|":9090 chaosmonkey + metrics"| order & catalog
  order & catalog -.-> dns
  ecr[("ECR<br/>images")] -.-> ecs
  ecs -.->|awslogs| cw["CloudWatch Logs<br/>report printed at the end"]
  fis["AWS FIS<br/>infrastructure faults"] -.->|stop task, CPU stress,<br/>network latency| ecs
```

## Cloud deployment: Azure

Step-by-step commands: [deploy-azure.md](deploy-azure.md) (Portuguese).

```mermaid
flowchart LR
  user((Internet)) -->|HTTPS| order
  subgraph env["Container Apps environment: cae-chaoslab"]
    order["order-service<br/>external ingress :8080<br/>internal port :9090"]
    catalog["catalog-service<br/>internal ingress :8081<br/>internal port :9090"]
    job["chaos-lab<br/>Container Apps Job, manual trigger"]
  end
  order -->|"http://catalog-service"| catalog
  job -->|load| order
  job -.->|":9090 chaosmonkey + metrics"| order & catalog
  acr[("Azure Container Registry")] -.->|"AcrPull via<br/>user-assigned identity"| env
  env -.-> law["Log Analytics<br/>report printed at the end"]
  cs["Azure Chaos Studio<br/>platform faults"] -.-> env
```

## CI pipeline

[ci.md](ci.md) has the details and the hand-off notes for operations.

```mermaid
flowchart LR
  trigger(["push to main / pull request / manual"]) --> test & images
  test["Testes<br/>./mvnw verify"] --> chaos
  images["Imagem × 3<br/>docker build, no push"]
  chaos["Experimento de caos<br/>run-lab.sh --lab.fail-on-slo-breach=true"] --> summary["Job summary<br/>+ chaos-report artifact"]
  chaos -->|"resilient breaks SLO"| fail(["job fails"])
```
