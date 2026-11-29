package ru.vsu.ingress.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class MetricsConfig {
    public final Counter totalRequests;
    public final Counter mirroredRequests;
    public final Counter mirrorDropped;

    public MetricsConfig(MeterRegistry registry) {
        this.totalRequests = Counter.builder("ingress_requests_total")
                .description("Total requests received by ingress")
                .register(registry);
                
        this.mirroredRequests = Counter.builder("ingress_mirror_total")
                .description("Total requests sent to mirror")
                .register(registry);
                
        this.mirrorDropped = Counter.builder("ingress_mirror_dropped")
                .description("Mirror requests that failed")
                .register(registry);
    }
}