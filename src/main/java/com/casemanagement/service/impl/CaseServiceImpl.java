package com.casemanagement.service.impl;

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

    // ── Create ───────────────────────────────────────────────────────────────

    @Override
    @Transactional
    public CaseResponse createCase(String idempotencyKey, CreateCaseRequest request) {

        // ── Idempotency check ────────────────────────────────────────────────
        // If the caller re-sends the same X-Idempotency-Key (e.g. due to a
        // network retry) we return the existing case instead of creating a dupe.
        if (idempotencyKey != null) {
            var existing = caseRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                log.info("Idempotent create hit: key={} caseId={}", idempotencyKey,
                         existing.get().getCaseId());
                return toResponse(existing.get());
            }
        }

        String resolvedKey = idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString();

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
        log.info("Case created: caseId={} caseNumber={} customer={}",
                 saved.getCaseId(), saved.getCaseNumber(), saved.getCustomerId());
        return toResponse(saved);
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
            : caseRepository.findAll()  // production: add Specification or Querydsl
                            .stream()
                            .filter(c -> c.getCustomerId().equals(customerId))
                            .toList();
        return cases.stream().map(this::toResponse).toList();
    }

    // ── Update status ─────────────────────────────────────────────────────────

    @Override
    @Transactional
    public CaseResponse updateCaseStatus(Long caseId, UpdateCaseStatusRequest request) {

        // Pessimistic write lock so no other transaction can read-modify-write
        // the same row concurrently.  @Version on the entity adds a second
        // guard: Hibernate will throw OptimisticLockException if the version
        // changed between our lock acquire and our save.
        CaseEntity c = caseRepository.findByIdWithLock(caseId)
            .orElseThrow(() -> new CaseNotFoundException(caseId));

        // ── Ownership validation ─────────────────────────────────────────────
        if (!c.getCustomerId().equals(request.customerId())) {
            throw new SecurityException(
                "Case %d does not belong to customer %s".formatted(caseId, request.customerId()));
        }

        CaseStatus targetStatus = request.status();

        // ── Idempotency: already in the target state ─────────────────────────
        if (c.getStatus() == targetStatus) {
            log.info("Idempotent status update: caseId={} already in status={}", caseId, targetStatus);
            return toResponse(c);
        }

        // ── Secondary idempotency: stale retry count ─────────────────────────
        // If the caller's retryCount is lower than what we already have recorded,
        // this is a late/duplicate delivery — ignore it.
        if (request.retryCount() != null && request.retryCount() < c.getRetryCount()) {
            log.warn("Stale update ignored: caseId={} callerRetry={} dbRetry={}",
                     caseId, request.retryCount(), c.getRetryCount());
            return toResponse(c);
        }

        // ── Validate transition ──────────────────────────────────────────────
        if (!CaseStatus.isValidTransition(c.getStatus(), targetStatus)) {
            throw new InvalidStatusTransitionException(c.getStatus(), targetStatus);
        }

        // ── Apply status-specific side effects ───────────────────────────────
        switch (targetStatus) {

            case REPAIR -> {
                if (request.failureReason() == null || request.failureReason().isBlank()) {
                    throw new IllegalArgumentException(
                        "failureReason is required when setting status to REPAIR");
                }
                CaseRepairReason reason = CaseRepairReason.builder()
                    .reasonCode(request.failureReason())
                    .repairNotes(request.repairNotes())
                    .build();
                c.addRepairReason(reason);
                c.setRetryCount(c.getRetryCount() + 1);
            }

            case SUCCESS, REJECTED -> c.setCompletedAt(OffsetDateTime.now());

            default -> { /* IN_PROGRESS / CREATED handled elsewhere */ }
        }

        c.setStatus(targetStatus);
        CaseEntity updated = caseRepository.save(c);

        log.info("Case status updated: caseId={} {} → {}", caseId, c.getStatus(), targetStatus);
        return toResponse(updated);
    }

    // ── Scheduler: claim cases ────────────────────────────────────────────────

    @Override
    @Transactional
    public List<CaseResponse> claimCasesForProcessing(String schedulerNodeId, int limit) {

        // FOR UPDATE SKIP LOCKED ensures each scheduler node in a multi-cluster
        // setup claims a distinct set of rows.  No two nodes will ever lock the
        // same row; they will simply skip it and move to the next one.
        List<CaseEntity> candidates = caseRepository.claimRepairableCases(limit);

        List<CaseEntity> claimed = candidates.stream()
            .filter(c -> {
                // compareAndSetStatus is an extra optimistic guard for the window
                // between claimRepairableCases acquiring the lock and this update.
                int rows = caseRepository.compareAndSetStatus(
                    c.getCaseId(), CaseStatus.IN_PROGRESS,
                    CaseStatus.REPAIR, c.getVersion());
                return rows > 0;
            })
            .map(c -> {
                // Re-fetch to get the updated version/status after compareAndSet.
                CaseEntity fresh = caseRepository.findById(c.getCaseId()).orElseThrow();

                // Log this attempt in replay history.
                CaseReplayHistory entry = CaseReplayHistory.builder()
                    .attemptNumber(fresh.getRetryCount() + 1)
                    .preReplayStatus(CaseStatus.REPAIR)
                    .outcome(ReplayOutcome.IN_PROGRESS)
                    .triggeredBy(schedulerNodeId)
                    .build();
                fresh.addReplayHistory(entry);
                return caseRepository.save(fresh);
            })
            .toList();

        log.info("Scheduler node {} claimed {} / {} candidate cases",
                 schedulerNodeId, claimed.size(), candidates.size());
        return claimed.stream().map(this::toResponse).toList();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private CaseEntity findOrThrow(Long caseId) {
        return caseRepository.findById(caseId)
            .orElseThrow(() -> new CaseNotFoundException(caseId));
    }

    private String generateCaseNumber() {
        // Format: CASE-<8 hex chars from UUID>  e.g. CASE-3F9A1B2C
        return "CASE-" + UUID.randomUUID().toString()
                             .replace("-", "")
                             .substring(0, 8)
                             .toUpperCase();
    }

    private CaseResponse toResponse(CaseEntity e) {
        List<CaseResponse.RepairReasonDto> reasons = e.getRepairReasons().stream()
            .map(r -> new CaseResponse.RepairReasonDto(
                r.getReasonId(),
                r.getReasonCode(),
                r.getRepairNotes(),
                r.getCreatedAt()))
            .toList();

        return new CaseResponse(
            e.getCaseId(),
            e.getCaseNumber(),
            e.getCustomerId(),
            e.getJourneyName(),
            e.getStatus(),
            e.getCaseRequest(),
            e.getRetryCount(),
            e.getMetadata(),
            reasons,
            e.getCreatedAt(),
            e.getUpdatedAt(),
            e.getCompletedAt(),
            e.getVersion()
        );
    }
}
