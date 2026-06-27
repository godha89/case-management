package com.casemanagement.config;

import com.casemanagement.enums.CaseStatus;
import com.casemanagement.repository.CaseRepository;
import io.micrometer.core.instrument.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

/**
 * Registers custom business metrics with Micrometer.
 *
 * These complement the automatic Spring Boot metrics (HTTP latency, JVM heap,
 * thread counts, HikariCP pool usage) and give you domain-level insight:
 *
 *   case.created.total           — counter, rate of new cases
 *   case.status.updated.total    — counter by (status, journey)
 *   case.claim.batch.size        — histogram, how many cases each scheduler run picks up
 *   case.repair.retry.count      — histogram, retry depth distribution
 *   case.by.status               — gauge, live count per status (good for alerting)
 *
 * Scrape with Prometheus → visualise in Grafana.
 * Alert on:  case.by.status{status="REPAIR"} > threshold
 *            case.status.updated.total{status="REJECTED"} rate spike
 */
@Configuration
@RequiredArgsConstructor
public class MetricsConfig {

    private final MeterRegistry   registry;
    private final CaseRepository  caseRepository;

    // Reusable counters — creating them once avoids registry lookup on every call
    private Counter caseCreatedCounter;
    private DistributionSummary claimBatchSizeSummary;
    private DistributionSummary repairRetryDepthSummary;

    @PostConstruct
    void init() {

        caseCreatedCounter = Counter.builder("case.created")
            .description("Total number of cases created")
            .register(registry);

        claimBatchSizeSummary = DistributionSummary.builder("case.claim.batch.size")
            .description("Number of REPAIR cases claimed per scheduler run")
            .publishPercentiles(0.5, 0.95, 0.99)
            .register(registry);

        repairRetryDepthSummary = DistributionSummary.builder("case.repair.retry.count")
            .description("Retry count at the time a case is sent to REPAIR")
            .publishPercentiles(0.5, 0.95, 0.99)
            .register(registry);

        // Live gauge per status — queries DB on each Prometheus scrape.
        // Keep the query fast: it hits the indexed status column.
        Arrays.stream(CaseStatus.values()).forEach(status ->
            Gauge.builder("case.by.status",
                    () -> caseRepository.countByStatus(status))
                .description("Live count of cases in each status")
                .tag("status", status.name())
                .register(registry));
    }

    // ── Increment helpers called from service layer ───────────────────────────

    public void recordCaseCreated() {
        caseCreatedCounter.increment();
    }

    public void recordStatusUpdate(CaseStatus status, String journeyName) {
        registry.counter("case.status.updated",
                "status",  status.name(),
                "journey", journeyName)
            .increment();
    }

    public void recordClaimBatch(int size) {
        claimBatchSizeSummary.record(size);
    }

    public void recordRepairRetryDepth(int retryCount) {
        repairRetryDepthSummary.record(retryCount);
    }
}
