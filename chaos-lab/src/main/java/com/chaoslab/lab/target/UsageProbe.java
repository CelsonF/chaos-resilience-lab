package com.chaoslab.lab.target;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/**
 * Mede o consumo de um serviço entre {@link #start()} e {@link #stop()}: CPU pela diferença do
 * contador {@code chaoslab.process.cpu.time}, requisições e latência por
 * {@code http.server.requests}, e memória pela média de amostras de {@code jvm.memory.used}.
 */
public class UsageProbe {

    private static final Duration SAMPLE_INTERVAL = Duration.ofSeconds(1);

    private final ServiceClient service;
    private final String businessUri;
    private final DoubleAdder memorySum = new DoubleAdder();
    private final LongAdder memorySamples = new LongAdder();
    private ScheduledExecutorService sampler;
    private Counters before;

    public UsageProbe(ServiceClient service, String businessUri) {
        this.service = service;
        this.businessUri = businessUri;
    }

    public void start() {
        before = counters();
        sampler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        sampler.scheduleAtFixedRate(this::sampleMemory, 0, SAMPLE_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    public ServiceUsage stop() {
        sampler.shutdownNow();
        Counters after = counters();
        long requests = Math.round(after.requests - before.requests);
        double serverSeconds = after.requestSeconds - before.requestSeconds;
        long samples = memorySamples.sum();
        return new ServiceUsage(
                service.name(),
                after.cpuSeconds - before.cpuSeconds,
                samples == 0 ? 0 : memorySum.sum() / samples / (1024 * 1024),
                requests,
                requests == 0 ? 0 : serverSeconds / requests * 1000);
    }

    private void sampleMemory() {
        try {
            memorySum.add(service.metric("jvm.memory.used", "VALUE"));
            memorySamples.increment();
        } catch (RuntimeException e) {
            // Uma amostra perdida não invalida a média.
        }
    }

    private Counters counters() {
        String uriTag = "uri:" + businessUri;
        return new Counters(
                service.metric("chaoslab.process.cpu.time", "COUNT"),
                service.metric("http.server.requests", "COUNT", uriTag),
                service.metric("http.server.requests", "TOTAL_TIME", uriTag));
    }

    private record Counters(double cpuSeconds, double requests, double requestSeconds) {
    }
}
