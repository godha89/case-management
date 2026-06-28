package com.casemanagement.service.impl;

import com.casemanagement.config.ObservabilityConfig.CaseMetrics;
import com.casemanagement.dto.request.CreateCaseRequest;
import com.casemanagement.dto.request.UpdateCaseStatusRequest;
import com.casemanagement.dto.response.CaseResponse;
import com.casemanagement.entity.CaseEntity;
import com.casemanagement.entity.CaseRepairReason;
import com.casemanagement.entity.CaseReplayHistory;
import com.casemanagement.enums.CaseStatus;
import com.casemanagement.enums.ReplayOutcome;
import com.casemanagement.exception.CaseNotFoundException;
import com.casemanagement.exception.InvalidStatusTransitionException;
import com.casemanagement.repository.CaseRepository;
import com.casemanagement.service.CaseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CaseServiceImpl implements CaseService {

    private final CaseRepository caseRepository;
    private final CaseMetrics    metrics;           // ← injected metrics bean

    // ── Create ───────────────────────────────────────────────────────────────

    @Override
    @Transactional
    public CaseResponse createCase(String idempotencyKey, CreateCaseRequest request) {
        return metrics.getCreateTimer().record(() -> {

            // Idempotency check
            if (idempotencyKey != null) {
                var existing = caseRepository.findByIdempotencyKey(idempotencyKey);
                if (existing.isPresent()) {
                    // TODO check for existing case if its status is in repair or in progress, then we can return the existing case instead of creating a new one.
                    metrics.getIdempotentCreateHit().increment();
                    log.info("Idempotent create hit: key={} existingCaseId={}",
                             idempotencyKey, existing.get().getCaseId());
                    return toResponse(existing.get());
                }
            }

            String resolvedKey = idempotencyKey != null
                ? idempotencyKey : UUID.randomUUID().toString();

            CaseEntity entity = CaseEntity.builder()
                .caseNumber(generateCaseNumber())
                .customerId(request.customerId())
                .journeyName(request.journeyName())
                .status(CaseStatus.CREATED)
                .caseRequest(request.caseRequest())
                .metadata(request.metadata())
                .idempotencyKey(resolvedKey)
                .retryCount(0)
                .build();

            CaseEntity saved = caseRepository.save(entity);
            metrics.getCaseCreated().increment();

            // Enrich MDC so subsequent lines in this request carry the new caseId
            MDC.put("caseId", String.valueOf(saved.getCaseId()));
            log.info("Case created: caseNumber={} customer={}",
                     saved.getCaseNumber(), saved.getCustomerId());

            return toResponse(saved);
        });
    }

    // ── Read ─────────────────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public CaseResponse getCase(Long caseId) {
        return toResponse(findOrThrow(caseId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CaseResponse> getCasesByCustomer(String customerId, String statusFilter) {
        List<CaseEntity> cases = (statusFilter != null)
            ? caseRepository.findByCustomerIdAndStatus(customerId, CaseStatus.valueOf(statusFilter))
            : caseRepository.findAll().stream()
                .filter(c -> c.getCustomerId().equals(customerId)).toList();
        return cases.stream().map(this::toResponse).toList();
    }

    // ── Update status ─────────────────────────────────────────────────────────

    @Override
    @Transactional
    public CaseResponse updateCaseStatus(Long caseId, UpdateCaseStatusRequest request) {
        return metrics.getUpdateStatusTimer().record(() -> {

            CaseEntity c = caseRepository.findByIdWithLock(caseId)
                .orElseThrow(() -> new CaseNotFoundException(caseId));

            // Ownership guard
            if (!c.getCustomerId().equals(request.customerId())) {
                throw new SecurityException(
                    "Case %d does not belong to customer %s".formatted(caseId, request.customerId()));
            }

            CaseStatus targetStatus = request.status();

            // Idempotency: already at target state
            if (c.getStatus() == targetStatus) {
                log.info("Idempotent status update: already in status={}", targetStatus);
                return toResponse(c);
            }

            // Secondary idempotency: stale retry count means late/duplicate delivery
            if (request.retryCount() != null && request.retryCount() < c.getRetryCount()) {
                log.warn("Stale update ignored: callerRetry={} dbRetry={}",
                         request.retryCount(), c.getRetryCount());
                return toResponse(c);
            }

            // Validate transition
            if (!CaseStatus.isValidTransition(c.getStatus(), targetStatus)) {
                throw new InvalidStatusTransitionException(c.getStatus(), targetStatus);
            }

            // Status-specific side effects
            switch (targetStatus) {
                case REPAIR -> {
                    if (request.failureReason() == null || request.failureReason().isBlank()) {
                        throw new IllegalArgumentException(
                            "failureReason is required when setting status to REPAIR");
                    }
                    c.addRepairReason(CaseRepairReason.builder()
                        .reasonCode(request.failureReason())
                        .repairNotes(request.repairNotes())
                        .build());
                    c.setRetryCount(c.getRetryCount() + 1);
                    metrics.getCaseStatusRepair().increment();
                }
                case SUCCESS -> {
                    c.setCompletedAt(OffsetDateTime.now());
                    metrics.getCaseStatusSuccess().increment();
                }
                case REJECTED -> {
                    c.setCompletedAt(OffsetDateTime.now());
                    metrics.getCaseStatusRejected().increment();
                }
                default -> { }
            }

            c.setStatus(targetStatus);
            CaseEntity updated = caseRepository.save(c);
            log.info("Case status updated to {}", targetStatus);
            return toResponse(updated);
        });
    }

    // ── Scheduler: claim cases ────────────────────────────────────────────────

    @Override
    @Transactional
    public List<CaseResponse> claimCasesForProcessing(String schedulerNodeId, int limit) {
        return metrics.getClaimTimer().record(() -> {

            List<CaseEntity> candidates = caseRepository.claimRepairableCases(limit);

            List<CaseEntity> claimed = candidates.stream()
                .filter(c -> {
                    int rows = caseRepository.compareAndSetStatus(
                        c.getCaseId(), CaseStatus.IN_PROGRESS,
                        CaseStatus.REPAIR, c.getVersion());
                    if (rows == 0) {
                        metrics.getSchedulerSkippedRace().increment();
                        log.warn("Optimistic race lost for caseId={} — skipping", c.getCaseId());
                        return false;
                    }
                    return true;
                })
                .map(c -> {
                    CaseEntity fresh = caseRepository.findById(c.getCaseId()).orElseThrow();
                    fresh.addReplayHistory(CaseReplayHistory.builder()
                        .attemptNumber(fresh.getRetryCount() + 1)
                        .preReplayStatus(CaseStatus.REPAIR)
                        .outcome(ReplayOutcome.IN_PROGRESS)
                        .triggeredBy(schedulerNodeId)
                        .build());
                    metrics.getSchedulerClaimedTotal().increment();
                    return caseRepository.save(fresh);
                })
                .toList();

            log.info("Scheduler node={} claimed={} skipped={}",
                     schedulerNodeId, claimed.size(),
                     candidates.size() - claimed.size());

            return claimed.stream().map(this::toResponse).toList();
        });
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private CaseEntity findOrThrow(Long caseId) {
        return caseRepository.findById(caseId)
            .orElseThrow(() -> new CaseNotFoundException(caseId));
    }

    private String generateCaseNumber() {
        return "CASE-" + UUID.randomUUID().toString()
                             .replace("-", "").substring(0, 8).toUpperCase();
    }

    private CaseResponse toResponse(CaseEntity e) {
        List<CaseResponse.RepairReasonDto> reasons = e.getRepairReasons().stream()
            .map(r -> new CaseResponse.RepairReasonDto(
                r.getReasonId(), r.getReasonCode(), r.getRepairNotes(), r.getCreatedAt()))
            .toList();
        return new CaseResponse(
            e.getCaseId(), e.getCaseNumber(), e.getCustomerId(), e.getJourneyName(),
            e.getStatus(), e.getCaseRequest(), e.getRetryCount(), e.getMetadata(),
            reasons, e.getCreatedAt(), e.getUpdatedAt(), e.getCompletedAt(), e.getVersion());
    }
}
