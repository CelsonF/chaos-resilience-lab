# Adding Chaos Monkey to a Spring Boot service

This guide takes what the lab does and turns it into steps for your own service. It targets Spring Boot 4
with [Chaos Monkey for Spring Boot](https://github.com/codecentric/chaos-monkey-spring-boot) 4.0.0. Every
detail below was checked against that version while building this project.

```mermaid
flowchart LR
  s1["1. Add the<br/>dependencies"] --> s2["2. Activate with the<br/>chaos-monkey profile"] --> s3["3. Choose what<br/>to watch"] --> s4["4. Expose the<br/>actuator safely"] --> s5["5. Attack at runtime"] --> s6["6. Measure and<br/>add resilience"] --> s7["7. Test it"]
```

## How it works

Chaos Monkey is a set of Spring AOP aspects. When a watched bean's public method runs, it decides, based on
`level`, whether to attack the call. Request assaults (latency, exception) hit that call. Runtime assaults
(memory, CPU, kill) hit the whole JVM, on demand or on a cron.

```mermaid
flowchart LR
  caller["HTTP request"] --> proxy
  subgraph app["Your service"]
    proxy["Spring AOP proxy"] --> watcher{"Bean watched?<br/>(rest-controller, service, ...)"}
    watcher -- no --> bean["Your bean"]
    watcher -- yes --> enabled{"chaos.monkey.enabled<br/>and attack this call?<br/>(1 in level)"}
    enabled -- no --> bean
    enabled -- yes --> assault{"Request assault"}
    assault -- latency --> sleep["sleep latency-range"] --> bean
    assault -- exception --> boom["throw RuntimeException<br/>(500 to the caller)"]
  end
  runtime["Runtime assaults:<br/>memory, CPU, kill app"] -.->|cron or /assaults/runtime/attack| app
```

## 1. Dependencies

```xml
<dependency>
    <groupId>de.codecentric</groupId>
    <artifactId>chaos-monkey-spring-boot</artifactId>
    <version>4.0.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aspectj</artifactId>
</dependency>
<!-- Required by Chaos Monkey 4.0.0 even if your service makes no HTTP calls:
     without it the application fails to start with NoClassDefFoundError: RestTemplateCustomizer. -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-restclient</artifactId>
</dependency>
```

Version matrix used here:

| Library | Version | Notes |
|---|---|---|
| Spring Boot | 4.0.x | Chaos Monkey 4.0.0 is compiled against 4.0.2. Newer Boot minors were not tested. |
| Chaos Monkey for Spring Boot | 4.0.0 | Use 3.x for Spring Boot 3. |
| Resilience4j | 2.4.0 (`resilience4j-spring-boot4`) | Its BOM does not list the Boot 4 starter yet: pin the version. |
| Java | 25 | Spring Boot 4 supports 17 and up. |

Optionally exclude `org.slf4j:jcl-over-slf4j` from Chaos Monkey: it duplicates classes that Spring
Framework 7 already brings (see the root [`pom.xml`](../pom.xml)).

## 2. Activate it

Chaos Monkey loads only when the `chaos-monkey` profile is active (or the system property
`LOAD_CHAOS_MONKEY=true` is set). Loaded is not the same as attacking: `chaos.monkey.enabled` decides that.

```yaml
spring:
  profiles:
    active: chaos-monkey

chaos:
  monkey:
    enabled: false          # loaded but idle; turn on at runtime
```

Keep `enabled: false` by default. Attacks then start only when someone asks for them, through the actuator.

## 3. Choose what to watch

```yaml
chaos:
  monkey:
    watcher:
      rest-controller: true   # what the lab uses: one attack decision per HTTP request
      service: false
      repository: false
      component: false
      rest-template: false
      web-client: false
      actuator-health: false
```

Pick **one** layer per experiment. With `rest-controller` and `service` both on, a request crosses two
watched beans and is attacked twice as often as `level` suggests. To target specific beans, use
`watcher.beans` or `watcher.bean-classes`, and `watcher.exclude-classes` to keep some out.

## 4. Expose the actuator safely

```yaml
management:
  server:
    port: 9090                    # in shared environments: keep the actuator off the public port
  endpoint:
    chaosmonkey:
      access: unrestricted        # Spring Boot 4 style; the endpoint is off by default
  endpoints:
    web:
      exposure:
        include: health,metrics,prometheus,chaosmonkey
```

> **Anyone who reaches `/actuator/chaosmonkey` can break your service.** Locally that is fine. Anywhere
> else: a separate management port that only the experiment runner can reach (what the deploy guides do),
> or authentication on the actuator, or both. See
> [best-practices-cloud.md](best-practices-cloud.md#security-guardrails).

## 5. Attack at runtime

| Method | Path | Body | Effect |
|---|---|---|---|
| `GET` | `/actuator/chaosmonkey/status` | | Whether attacks are on. |
| `POST` | `/actuator/chaosmonkey/enable` | | Start attacking. |
| `POST` | `/actuator/chaosmonkey/disable` | | Stop attacking. |
| `GET` | `/actuator/chaosmonkey/assaults` | | Current assault settings. |
| `POST` | `/actuator/chaosmonkey/assaults` | JSON, camelCase | Change only the fields you send. |
| `GET`/`POST` | `/actuator/chaosmonkey/watchers` | JSON | Read or change watchers. |
| `POST` | `/actuator/chaosmonkey/assaults/runtime/attack` | | Fire the runtime assaults now. |

```bash
# Latency: 1 call in 3 waits 1-3 s
curl -X POST localhost:8081/actuator/chaosmonkey/assaults -H 'Content-Type: application/json' \
  -d '{"level":3,"latencyActive":true,"latencyRangeStart":1000,"latencyRangeEnd":3000,"exceptionsActive":false}'
curl -X POST localhost:8081/actuator/chaosmonkey/enable
```

Assault fields:

| Field | Type | Meaning |
|---|---|---|
| `level` | int | 1 attacks every watched call; N attacks about one in N. |
| `deterministic` | bool | `true` attacks exactly every Nth call instead of at random. |
| `latencyActive`, `latencyRangeStart`, `latencyRangeEnd` | bool, ms, ms | Sleep a random time in the range. |
| `exceptionsActive`, `exception` | bool, object | Throw; default is `RuntimeException`. `exception.type` picks another class. |
| `memoryActive`, `memoryFillTargetFraction`, ... | | Fill the heap gradually (runtime assault). |
| `cpuActive`, `cpuLoadTargetFraction`, `cpuMillisecondsHoldLoad` | | Burn CPU for a while (runtime assault). |
| `killApplicationActive`, `killApplicationCronExpression` | | Exit the JVM. Only where an orchestrator restarts it. |

Things that bite:

- **The update is partial.** `POST /assaults` changes only the fields you send. Send every `...Active` flag
  explicitly, or an old assault stays on. The lab's `Assaults.requestBody()` does this.
- **State is per instance and in memory.** With three replicas behind a load balancer, your call reaches one.
  Run experiments with one replica, call every instance, or set the assaults through configuration so every
  replica starts with them.
- **A restart forgets runtime changes.** Configuration wins again.

## 6. Measure, then add resilience

Chaos without measurement is just an outage. Before turning anything on, write down the steady state: for
example "99% of quotes in under 800 ms". Then attack and compare. That is what `chaos-lab` automates.

When the measurement shows the problem, add resilience at the **caller**, not at the faulty service:

```java
@Retry(name = "catalog", fallbackMethod = "lastKnownProduct")   // outermost: the only fallback
@CircuitBreaker(name = "catalog")
@Bulkhead(name = "catalog")
public ProductSnapshot fetchProduct(long productId) { ... }
```

```yaml
resilience4j:
  circuitbreaker:
    instances:
      catalog:
        sliding-window-type: TIME_BASED   # count-based windows of 20 opened by chance with retries
        sliding-window-size: 10
        minimum-number-of-calls: 20
        failure-rate-threshold: 50
        record-exceptions: [org.springframework.web.client.ResourceAccessException,
                            org.springframework.web.client.HttpServerErrorException]
        ignore-exceptions: [com.example.ProductNotFoundException,
                            io.github.resilience4j.bulkhead.BulkheadFullException]
  retry:
    instances:
      catalog:
        max-attempts: 3
        wait-duration: 50ms
        enable-exponential-backoff: true
        enable-randomized-wait: true
```

Lessons the lab measured:

1. **Put the fallback only on the outermost annotation.** On `@CircuitBreaker` it hides failures from
   `@Retry`, and nothing is retried.
2. **Every timeout needs a number.** A client without a read timeout waits as long as the fault lasts.
3. **Retries amplify load.** 3 attempts sent 1.3–1.4 catalog calls per request under 25–33% failures. Size the
   downstream service for it.
4. **Retries × timeout must fit the SLO.** 3 × 300 ms pushed p95 to 804 ms against an 800 ms target;
   3 × 200 ms gave 576 ms.
5. **With a record-exceptions list, every other exception counts as success.** Ignore `BulkheadFullException`
   and client errors explicitly, or they distort the failure rate.
6. **A 404 is not a failure.** Map it to an exception the circuit breaker and the retry ignore.

## 7. Test it

Drive Chaos Monkey from a `@SpringBootTest`, through the same actuator API an operator would use. A shortened
version of [`ChaosMonkeyAssaultTest`](../catalog-service/src/test/java/com/chaoslab/catalog/ChaosMonkeyAssaultTest.java):

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChaosMonkeyAssaultTest {

    @LocalServerPort int port;   // org.springframework.boot.test.web.server.LocalServerPort in Boot 4

    @Test
    void exceptionAssaultTurnsResponsesIntoServerErrors() {
        post("/actuator/chaosmonkey/assaults", Map.of("level", 1, "exceptionsActive", true));
        post("/actuator/chaosmonkey/enable", null);

        assertThat(status("/products/1")).isEqualTo(500);
    }

    @AfterEach
    void calmDown() {   // never leak an attack into the next test
        post("/actuator/chaosmonkey/disable", null);
        post("/actuator/chaosmonkey/assaults", Map.of("latencyActive", false, "exceptionsActive", false));
    }
}
```

For the caller's resilience, test against a fake downstream you control instead of Chaos Monkey, as
[`ResilienceBehaviourTest`](../order-service/src/test/java/com/chaoslab/order/ResilienceBehaviourTest.java)
does. Then you can assert exact counts: three attempts, zero calls while the circuit is open.

## Checklist

- [ ] `chaos-monkey` profile only where experiments are allowed.
- [ ] `chaos.monkey.enabled: false` by default.
- [ ] One watcher layer per experiment.
- [ ] Actuator on a private port or behind authentication.
- [ ] Steady-state metric and SLO written down before the first attack.
- [ ] Every outgoing call has a timeout.
- [ ] Fallback on the outermost resilience layer.
- [ ] Tests reset Chaos Monkey after each case.
- [ ] A way to stop: `POST /actuator/chaosmonkey/disable` or a restart.
