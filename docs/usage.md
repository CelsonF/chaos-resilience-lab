# Using the lab

## Requirements

- Java 25 or newer on the `PATH`. Maven comes with the wrapper (`./mvnw`).
- Ports 8080 and 8081 free.
- Docker only if you want the container images.

## Run every scenario

```bash
scripts/run-lab.sh
```

The script builds the three modules, starts `catalog-service` and `order-service` in the background and runs
`chaos-lab`. It stops both services when it ends, even on failure. A full run takes about 6 minutes:

```mermaid
gantt
  dateFormat mm:ss
  axisFormat %M:%S
  title One full run (40 req/s, 20 s per run)
  section Setup
  Build and start services   :a1, 00:00, 40s
  Global warmup (both modes) :a2, after a1, 30s
  section Scenarios × 2 modes
  linha-de-base              :b1, after a2, 50s
  latencia                   :b2, after b1, 56s
  excecoes                   :b3, after b2, 50s
  tempestade                 :b4, after b3, 55s
  queda-do-catalogo          :b5, after b4, 50s
```

Output:

| File | Content |
|---|---|
| `reports/<timestamp>/relatorio.md` | Human report: resilience table, cost table, naive vs resilient reading, price assumptions. |
| `reports/<timestamp>/resultado.json` | Every raw number, for scripts and dashboards. |
| `target/lab-logs/*.log` | Logs of both services, including each Chaos Monkey attack. |

## Change the run from the command line

Every `lab.*` property in [`chaos-lab/src/main/resources/application.yml`](../chaos-lab/src/main/resources/application.yml)
can be overridden:

```bash
# Two scenarios, more traffic, longer runs
scripts/run-lab.sh --lab.only=latencia,queda-do-catalogo --lab.load.rps=80 --lab.load.duration=60s

# Only the protected path, and fail the process if it breaks the SLO (CI gate)
scripts/run-lab.sh --lab.modes=resilient --lab.fail-on-slo-breach=true

# Skip the build when the jars are fresh
SKIP_BUILD=true scripts/run-lab.sh --lab.only=excecoes
```

| Property | Default | Meaning |
|---|---|---|
| `lab.modes` | `naive,resilient` | Which order-service paths to compare. |
| `lab.only` | empty (all) | Scenario names to run. |
| `lab.load.rps` | `40` | Requests per second, open model. |
| `lab.load.duration` | `20s` | Measured window of each run. |
| `lab.load.warmup` | `5s` | Fault-free warmup before each run. |
| `lab.load.initial-warmup` | `15s` | Fault-free warmup per mode before the first scenario. |
| `lab.slo.availability` | `0.99` | Minimum share of useful responses. |
| `lab.slo.p95` | `800ms` | Maximum p95 latency. |
| `lab.cost.capacity.target-rps` | `200` | Production traffic for the cost projection. |
| `lab.fail-on-slo-breach` | `false` | Exit code 1 if a `resilient` run breaks the SLO. |
| `lab.print-report` | `false` | Also print the report to the log (useful in the cloud). |

## Add a scenario

Scenarios are YAML. Each one names Chaos Monkey assaults and the service to attack:

```yaml
lab:
  scenarios:
    - name: lentidao-leve
      description: 1 in 10 catalog calls takes 300-600 ms
      target: catalog        # or: order
      assaults:
        level: 10            # attack about 1 call in 10
        latency-active: true
        latency-range-start: 300
        latency-range-end: 600
```

Supported assault fields: `level`, `deterministic`, `latency-active`, `latency-range-start`,
`latency-range-end`, `exceptions-active`. Latency and exceptions are always sent, as off when the scenario
leaves them out, so a scenario never inherits the previous one's attacks.

## Compare two resilience configurations

The services read any property from environment variables, so you can try a configuration without
recompiling. This is how the lab chose the current 3 × 200 ms retry:

```bash
SKIP_BUILD=true RESILIENCE4J_RETRY_INSTANCES_CATALOG_MAXATTEMPTS=2 \
  scripts/run-lab.sh --lab.modes=resilient --lab.only=latencia --lab.report-dir=reports/retry-2x

SKIP_BUILD=true CATALOG_RESILIENT_READTIMEOUT=150ms \
  scripts/run-lab.sh --lab.modes=resilient --lab.only=latencia --lab.report-dir=reports/timeout-150
```

Environment names follow Spring Boot: dots become `_`, dashes disappear, all upper case
(`catalog.resilient.read-timeout` → `CATALOG_RESILIENT_READTIMEOUT`).

What the lab found this way, in the `latencia` scenario:

| Setting | p95 | Answers from cache | Catalog calls per request | Verdict |
|---|---:|---:|---:|---|
| 3 attempts × 300 ms | 804 ms | | | 4 ms over the 800 ms SLO |
| 2 attempts × 300 ms | 667 ms | 10.2% | 1.34 | within SLO, staler prices |
| **3 attempts × 200 ms** | **599 ms** | **3.6%** | **1.44** | **chosen**: fresher and faster for ~7% more calls |

Before that, a circuit breaker with a count-based window of 20 calls opened by chance under 25–33% failures
(every retry counts) and served more than half of the latency scenario from cache. A 10 s time-based window
with at least 20 calls fixed it.

## Attack by hand

Start the services in two terminals:

```bash
./mvnw -pl catalog-service spring-boot:run
```

```bash
./mvnw -pl order-service spring-boot:run
```

Then:

```bash
# 1 call in 3 to the catalog now takes 1-3 s
curl -X POST localhost:8081/actuator/chaosmonkey/assaults -H 'Content-Type: application/json' \
  -d '{"level":3,"latencyActive":true,"latencyRangeStart":1000,"latencyRangeEnd":3000}'
curl -X POST localhost:8081/actuator/chaosmonkey/enable

curl -i localhost:8080/api/naive/quotes/7       # sometimes 3 s
curl -i localhost:8080/api/resilient/quotes/7   # stays under ~0.8 s; see the X-Quote-Source header

curl localhost:8080/actuator/circuitbreakers    # circuit breaker state
curl -X POST localhost:8081/actuator/chaosmonkey/disable
```

## Read the report

```mermaid
flowchart LR
  q1{"Resilient run<br/>meets the SLO?"} -- no --> tune["Tune timeouts, retries,<br/>circuit breaker; compare configs"]
  q1 -- yes --> q2{"Many degraded<br/>responses?"}
  q2 -- yes --> fresh["Circuit opens too easily<br/>or timeout too short:<br/>users see stale prices"]
  q2 -- no --> q3{"Catalog calls per<br/>request well above 1?"}
  q3 -- yes --> size["Retries amplify load:<br/>size the catalog for it"]
  q3 -- no --> ok(["Good trade-off"])
```

| Column | What to look for |
|---|---|
| Availability | Useful responses (live + degraded) ÷ requests. |
| Degraded | Answers from the last known price. High values mean users see stale data. |
| p50 / p95 / p99 | Measured from when each request *should* have left, so slow periods are not hidden. |
| Catalog calls per request | Above 1: retries amplify downstream load. Below 1: the circuit is shielding the catalog. |
| Barred by the circuit | Calls the open circuit answered without touching the catalog. |
| CPU ms/req, replicas, US$/month | Projection for `target-rps`. A one-replica swing between runs is local noise. |
| Failure cost per hour | Failed requests × `failure-cost-usd`. The price of not being resilient. |

A real report from a local run: [exemplo-relatorio.md](exemplo-relatorio.md).

## Tests

```bash
./mvnw test
```

| Module | What the tests prove |
|---|---|
| `catalog-service` | Chaos Monkey turned on through the actuator turns calls into 500s and delays responses. |
| `order-service` | Against a fake catalog: 3 retries, fallback to the last price, 503 without cache, circuit opening and stopping calls, timeout bounding latency, 404 not counted as failure. |
| `chaos-lab` | Cost model math, percentiles, load generator classification, report rendering. |
