# Chaos engineering on AWS and Azure: best practices

How to take what this lab does locally into a cloud environment without turning an experiment into an
incident. The step-by-step commands are in [deploy-aws.md](deploy-aws.md) and
[deploy-azure.md](deploy-azure.md) (Portuguese); this page is about the decisions around them.

- [Principles](#principles)
- [Rollout path](#rollout-path)
- [Two layers of faults](#two-layers-of-faults)
- [Reference architecture](#reference-architecture)
- [Security guardrails](#security-guardrails)
- [Stop conditions](#stop-conditions)
- [Observability](#observability)
- [Cost control](#cost-control)
- [AWS specifics](#aws-specifics)
- [Azure specifics](#azure-specifics)
- [Service mapping](#service-mapping)
- [Readiness checklist](#readiness-checklist)

## Principles

1. **Start from a steady state you can measure.** "p95 under 800 ms and 99% of requests useful" is
   testable; "the system works" is not.
2. **Write the hypothesis before the attack.** "If 1 in 3 catalog calls takes 2 s, quotes stay within the SLO
   and fewer than 5% come from the cache."
3. **Keep the blast radius small, then grow it.** One service, one replica, a share of traffic, a time limit.
4. **Always have a stop button.** Automatic stop conditions plus a manual way to turn every fault off.
5. **Automate and repeat.** An experiment run once is a demo. In a pipeline it is a regression test for
   resilience.
6. **Put cost in the same report.** Retries, replicas and fallbacks cost money, and failures do too. This lab
   reports both so the trade-off is visible.

```mermaid
flowchart LR
  ss["Define steady state<br/>(SLO metrics)"] --> hyp["Write hypothesis"]
  hyp --> plan["Plan blast radius<br/>and stop conditions"]
  plan --> run["Run the experiment"]
  run --> obs["Observe: SLO,<br/>degradation, cost"]
  obs --> learn{"Hypothesis held?"}
  learn -- no --> fix["Fix: timeouts, retries,<br/>circuit breaker, capacity"] --> run
  learn -- yes --> widen["Widen the blast radius<br/>or automate it"] --> ss
```

## Rollout path

Move one stage at a time, and only when the previous one is boring.

```mermaid
flowchart LR
  local["Local<br/>scripts/run-lab.sh"] --> ci["CI<br/>gate on every PR"]
  ci --> staging["Staging in the cloud<br/>1 replica, scheduled lab"]
  staging --> gameday["Game day<br/>app + infra faults,<br/>team watching"]
  gameday --> prod["Production<br/>small share of traffic,<br/>business hours, stop conditions"]
```

| Stage | Faults | Blast radius | Who watches |
|---|---|---|---|
| Local | Chaos Monkey | your machine | you |
| CI | Chaos Monkey, SLO gate | runner | the pipeline |
| Staging | Chaos Monkey + FIS / Chaos Studio | one environment, one replica | the team, async |
| Game day | both layers, combined | staging or a canary | the whole team, live |
| Production | carefully chosen faults | a canary or a percentage, time boxed | on-call, live |

## Two layers of faults

Chaos Monkey breaks the application from the inside. The cloud services break the platform around it. You
need both: they find different problems.

```mermaid
flowchart TB
  subgraph applayer["Application layer: Chaos Monkey for Spring Boot"]
    a1["Latency in a controller or service"]
    a2["Exceptions"]
    a3["Heap pressure, CPU burn, JVM exit"]
  end
  subgraph infralayer["Infrastructure layer: AWS FIS / Azure Chaos Studio"]
    i1["Stop tasks, replicas or nodes"]
    i2["Network latency and packet loss"]
    i3["CPU or memory stress on the host"]
    i4["Zone or dependency outage"]
  end
  applayer --> q1["Does the caller handle a slow or failing dependency?"]
  infralayer --> q2["Does the platform reschedule, rebalance and recover?"]
```

| | Chaos Monkey | AWS FIS / Azure Chaos Studio |
|---|---|---|
| Where it runs | inside the JVM, via AOP | control plane of the cloud |
| Precision | one bean, one method, 1 in N calls | resource, task, node, zone |
| Setup | a dependency and a profile | IAM / RBAC, experiment templates |
| Good for | resilience patterns in code | orchestration, networking, capacity |
| Stops by | `/actuator/chaosmonkey/disable` | stop conditions, experiment cancel |

## Reference architecture

The same shape on both clouds. Experiments run from inside the private network, and nothing chaos-related is
reachable from the internet.

```mermaid
flowchart LR
  internet((Internet)) --> edge["Edge<br/>ALB / Container Apps ingress"]
  subgraph private["Private network: VPC / Container Apps environment"]
    edge -->|"app port only"| order["order-service"]
    order --> catalog["catalog-service"]
    runner["chaos-lab job<br/>scheduled"] -->|load| order
    runner -.->|"management port 9090<br/>(private)"| order & catalog
  end
  infra["FIS / Chaos Studio"] -.->|infra faults| private
  alarms["SLO alarms<br/>CloudWatch / Azure Monitor"] -.->|stop condition| infra
  private -.-> logs["Logs and metrics"] -.-> alarms
  runner -.-> store[("S3 / Blob Storage<br/>resultado.json history")]
```

## Security guardrails

- **Never expose `/actuator/chaosmonkey` publicly.** Put the actuator on its own port
  (`MANAGEMENT_SERVER_PORT=9090`) and allow it only from the runner: a security group rule on AWS, an
  internal additional port on Azure.
- **Activate Chaos Monkey only where experiments are allowed.** Activate the `chaos-monkey` profile through
  environment configuration in staging, not in the image. Production images can leave the profile off.
- **Least privilege for the experiment runner.** On AWS, the FIS role can act only on resources with a
  specific tag (for example `chaos=allowed`). On Azure, give the Chaos Studio experiment identity the narrowest
  role, scoped to the target resources.
- **No long-lived secrets in CI.** Use OIDC: `aws-actions/configure-aws-credentials` with an IAM role, or
  `azure/login` with a federated credential.
- **Audit trail.** CloudWatch Logs or Log Analytics keep every Chaos Monkey attack line; CloudTrail and the
  Azure Activity Log keep the FIS and Chaos Studio runs.

## Stop conditions

Every experiment in a shared environment needs an automatic brake tied to the steady state.

```mermaid
sequenceDiagram
  participant X as FIS / Chaos Studio
  participant S as Services
  participant M as CloudWatch / Azure Monitor
  participant R as chaos-lab

  X->>S: inject fault
  R->>S: load + Chaos Monkey assaults
  S-->>M: metrics (5xx rate, p95)
  M->>M: SLO alarm breached
  M-->>X: stop condition
  X->>S: roll back fault
  R->>S: POST /actuator/chaosmonkey/disable (end of run or timeout)
```

- **AWS FIS:** stop conditions are CloudWatch alarms, part of the experiment template. When the alarm fires,
  FIS stops the experiment.
- **Azure Chaos Studio:** do not count on an alarm-based stop like FIS has; check the current documentation.
  Keep fault durations short, and wire an Azure Monitor alert to an action that cancels the experiment.
- **Chaos Monkey:** the lab always disables attacks at the end of each run and in a `finally` block. A restart
  also clears runtime changes.

## Observability

What to watch during an experiment, and where:

| Signal | Source in this project | AWS | Azure |
|---|---|---|---|
| Availability, latency percentiles | chaos-lab report | CloudWatch metrics from logs, ALB metrics | Container Apps metrics, Application Insights |
| Circuit breaker state, retries | `/actuator/circuitbreakers`, `resilience4j.*` metrics | CloudWatch via OTel / ADOT | Azure Monitor managed Prometheus |
| CPU, memory per service | `chaoslab.process.cpu.time`, `jvm.memory.used` | Container Insights | Container Apps metrics |
| Attacks | Chaos Monkey log lines | CloudWatch Logs | Log Analytics `ContainerAppConsoleLogs_CL` |
| Prometheus format | `/actuator/prometheus` on both services | Amazon Managed Service for Prometheus | Azure Monitor managed Prometheus |

Tag every metric with the experiment name (the lab tags services with `application`) so you can compare runs.

## Cost control

- **Tag everything** (`project=chaos-resilience-lab`) and turn the tag into a cost allocation filter.
- **Set a budget with an alert** before the first deploy: AWS Budgets or Azure Cost Management budgets.
- **Scale to zero between experiments.** ECS desired count 0; Container Apps `minReplicas: 0` for apps that
  can cold start. Jobs cost nothing when they are not running.
- **Delete the whole environment** after a game day: the deploy guides end with a cleanup section.
- **Calibrate the lab's cost model** with the real task size and the real bill. Compare the projection with
  Cost Explorer or Cost Management after a week.
- **Mind the hidden costs:** load balancer LCUs, NAT Gateway, log ingestion, data transfer. The lab's model
  leaves them out on purpose and says so in every report.

## AWS specifics

- **Compute:** ECS on Fargate is the closest to this lab (one task = one replica). On EKS, Chaos Monkey works
  the same way; FIS adds pod faults.
- **FIS for ECS:** actions such as `aws:ecs:stop-task`, `aws:ecs:task-cpu-stress` and
  `aws:ecs:task-network-latency`. The task-level actions have prerequisites in the task definition; check the
  FIS documentation for your platform version before planning an experiment.
- **Networking:** private subnets with VPC endpoints for ECR, Logs and S3 in staging; the guide uses the
  default VPC only to keep the lab short.
- **Service discovery:** Cloud Map DNS (`catalog-service.chaoslab.local`) lets the lab reach both the app port
  and the management port.
- **Savings:** Graviton (ARM) Fargate is about 20% cheaper per vCPU-hour; Fargate Spot fits the chaos-lab job.

## Azure specifics

- **Compute:** Container Apps for the lab. AKS if you need Chaos Studio's Chaos Mesh faults inside the
  cluster.
- **Chaos Studio:** targets must be onboarded before an experiment can use them, and the experiment's managed
  identity needs a role on each target. Check which fault types support your resource type before you plan.
- **Networking:** internal ingress for every service that is not the edge; management port as an internal
  additional port mapping.
- **Identity:** a user-assigned managed identity with `AcrPull` keeps image pulls passwordless.
- **Plans:** with steady traffic, compare the Dedicated plan (cheaper vCPU-hour plus a management fee) with
  the Consumption plan, which also bills per request.

## Service mapping

| Need | AWS | Azure |
|---|---|---|
| Container runtime | ECS Fargate, EKS | Container Apps, AKS |
| Image registry | ECR | Azure Container Registry |
| Edge | Application Load Balancer | Container Apps ingress, Application Gateway, Front Door |
| Service discovery | Cloud Map, Service Connect | Container Apps internal DNS |
| Run the lab on demand or on a schedule | ECS run-task, EventBridge Scheduler | Container Apps Jobs (manual or schedule trigger) |
| Infrastructure faults | AWS Fault Injection Service | Azure Chaos Studio |
| Stop conditions | CloudWatch alarms in the FIS template | Azure Monitor alerts, short fault durations |
| Logs | CloudWatch Logs | Log Analytics |
| Metrics, Prometheus | CloudWatch, Amazon Managed Prometheus | Azure Monitor, managed Prometheus |
| Report history | S3 | Blob Storage |
| CI credentials | IAM role with GitHub OIDC | Entra ID federated credential |
| Budget alerts | AWS Budgets | Cost Management budgets |

## Readiness checklist

Before the first experiment in a cloud environment:

- [ ] Steady-state SLO written down and visible on a dashboard.
- [ ] Hypothesis written for the experiment.
- [ ] Actuator on a private port; Chaos Monkey endpoint unreachable from the internet (try it).
- [ ] One replica per service for app-level experiments, or a way to reach every instance.
- [ ] Stop condition: an alarm tied to the SLO (FIS) or an alert plus a short duration (Chaos Studio).
- [ ] Manual kill switch tested: `chaosmonkey/disable`, experiment cancel, scale to zero.
- [ ] Least-privilege identity for FIS / Chaos Studio, scoped by tag or resource.
- [ ] Budget alert set; resources tagged.
- [ ] Team and on-call told about the window.
- [ ] Report destination ready (S3 / Blob) to compare with the next run.
