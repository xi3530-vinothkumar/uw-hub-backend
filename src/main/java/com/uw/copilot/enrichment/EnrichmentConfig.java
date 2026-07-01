package com.uw.copilot.enrichment;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Spring configuration for the enrichment subsystem.
 *
 * <p>Provides the bounded {@link Executor} used by {@link EnrichmentService} to run
 * peril lookups off the RabbitMQ consumer thread. Three threads is intentionally small —
 * enrichment calls external HTTP endpoints, and we do not want to starve other executor
 * pools or saturate the peril APIs.
 *
 * <p>Resilience4J circuit-breaker settings for "nominatim", "fema", and "usgs" are
 * declared in {@code application.yml} under
 * {@code resilience4j.circuitbreaker.instances.*} (see that file for thresholds and
 * timeouts). This class only wires Spring beans; it does not duplicate yml config.
 */
@Configuration
public class EnrichmentConfig {

    /**
     * A fixed thread pool of 3 for running enrichment adapters.
     *
     * <p>Named "enrichmentExecutor" so it can be injected by name if multiple
     * {@link Executor} beans exist in the application context (e.g. alongside a
     * Spring @Async task executor).
     */
    @Bean(name = "enrichmentExecutor")
    public Executor enrichmentExecutor() {
        return Executors.newFixedThreadPool(3);
    }
}
