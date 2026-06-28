package com.casemanagement.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.Getter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers domain-specific Micrometer metrics.
 *
 * These are exposed on /actuator/prometheus and can be scraped by Prometheus
 * and visualised in Grafana.  Key dashboards to build from these metrics:
 *
 *   ┌──────────────────────────────────────────────────────────────────┐
 *   │ case_created_total          – rate of new cases per minute       │
 *   │ case_status_update_total    – transitions broken down by status  │
 *   │ case_claimed_total          – scheduler throughput per node      │
 *   │ case_service_duration       – p50/p95/p99 latency per operation  │
 *   │ hikaricp_connections_active – live DB pool utilisation           │
 *   │ jvm_threads_live            – virtual thread count under load    │
 *   └──────────────────────────────────────────────────────────────────┘
 *
 * Inject CaseMetrics wherever you need to record an event, e.g.:
 *
 *   caseMetrics.caseCreated().increment();
 *   caseMetrics.statusUpdateTimer()
 *              .record(() -> repository.save(entity));
 */
@Configuration
public class ObservabilityConfig {

    @Bean
    public CaseMetrics caseMetrics(MeterRegistry registry) {
        return new CaseMetrics(registry);
    }

    @Getter
    public static class CaseMetrics {

        // ── Counters ──────────────────────────────────────────────────────────
        private final Counter caseCreated;
        private final Counter caseStatusSuccess;
        private final Counter caseStatusRepair;
        private final Counter caseStatusRejected;
        private final Counter schedulerClaimedTotal;
        private final Counter schedulerSkippedRace;   // lost optimistic lock
        private final Counter idempotentCreateHit;    // duplicate key hits

        // ── Timers (p50 / p95 / p99 latency) ─────────────────────────────────
        private final Timer createTimer;
        private final Timer updateStatusTimer;
        private final Timer claimTimer;

        CaseMetrics(MeterRegistry r) {

            this.caseCreated          = Counter.builder("case.created.total")
                .description("Total cases created")
                .register(r);

            this.caseStatusSuccess    = Counter.builder("case.status.update.total")
                .tag("status", "SUCCESS")
                .description("Cases moved to SUCCESS")
                .register(r);

            this.caseStatusRepair     = Counter.builder("case.status.update.total")
                .tag("status", "REPAIR")
                .description("Cases moved to REPAIR")
                .register(r);

            this.caseStatusRejected   = Counter.builder("case.status.update.total")
                .tag("status", "REJECTED")
                .description("Cases moved to REJECTED")
                .register(r);

            this.schedulerClaimedTotal = Counter.builder("case.scheduler.claimed.total")
                .description("Cases claimed by scheduler for replay")
                .register(r);

            this.schedulerSkippedRace  = Counter.builder("case.scheduler.skipped.total")
                .description("Cases skipped due to optimistic lock race")
                .register(r);

            this.idempotentCreateHit   = Counter.builder("case.idempotent.hit.total")
                .description("Duplicate creation attempts caught by idempotency key")
                .register(r);

            this.createTimer = Timer.builder("case.service.duration")
                .tag("operation", "create")
                .description("Latency of case creation")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(r);

            this.updateStatusTimer = Timer.builder("case.service.duration")
                .tag("operation", "updateStatus")
                .description("Latency of status update")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(r);

            this.claimTimer = Timer.builder("case.service.duration")
                .tag("operation", "claim")
                .description("Latency of scheduler claim batch")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(r);
        }
    }
}
