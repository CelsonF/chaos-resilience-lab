package com.chaoslab.catalog;

import java.lang.management.ManagementFactory;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/**
 * Tempo de CPU acumulado do processo, em segundos. O chaos-lab lê a diferença antes e depois de
 * cada experimento para saber quanta CPU o serviço gastou — base do cálculo de custo.
 */
@Component
public class ProcessCpuMetrics implements MeterBinder {

    @Override
    public void bindTo(MeterRegistry registry) {
        if (!(ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)) {
            return;
        }
        FunctionCounter.builder("chaoslab.process.cpu.time", os,
                        bean -> bean.getProcessCpuTime() / (double) TimeUnit.SECONDS.toNanos(1))
                .baseUnit("seconds")
                .description("Tempo de CPU consumido pela JVM desde a partida")
                .register(registry);
    }
}
