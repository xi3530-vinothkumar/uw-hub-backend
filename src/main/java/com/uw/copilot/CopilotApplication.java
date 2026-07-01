package com.uw.copilot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * AI-Driven Commercial Property Underwriting Co-Pilot — orchestration service.
 * See docs/HLD.md and docs/LLD.md. This is the system of record and decision authority.
 *
 * {@code @EnableScheduling} activates the activity-based watchdog (F3 / {@link com.uw.copilot.orchestration.Watchdog}).
 */
@SpringBootApplication
@EnableScheduling
public class CopilotApplication {
    public static void main(String[] args) {
        SpringApplication.run(CopilotApplication.class, args);
    }
}
