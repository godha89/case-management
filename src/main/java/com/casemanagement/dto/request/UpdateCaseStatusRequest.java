package com.casemanagement.dto.request;

import com.casemanagement.enums.CaseStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Payload for PATCH /v1/cases/{caseId}/status
 *
 * When status = REPAIR  → failureReason is required.
 * When status = SUCCESS → failureReason is ignored.
 *
 * The customerId + journeyName are verified against the stored case to prevent
 * cross-customer updates.
 */
public record UpdateCaseStatusRequest(

    @NotBlank(message = "customerId is required")
    String customerId,

    @NotBlank(message = "journeyName is required")
    String journeyName,

    /**
     * Target status. Accepted values via this endpoint: SUCCESS, REPAIR, REJECTED.
     * IN_PROGRESS is set internally by the claim endpoint; CREATED is the initial state.
     */
    @NotNull(message = "status is required")
    CaseStatus status,

    /**
     * Short machine-readable code identifying why the case went to REPAIR.
     * Required when status = REPAIR.
     */
    String failureReason,

    /** Human-readable detail to accompany failureReason (optional). */
    String repairNotes,

    /**
     * Current retry count from the caller's perspective.
     * Used as a secondary idempotency guard: if the DB already shows a higher
     * retry count, the update is treated as a duplicate and ignored.
     */
    Integer retryCount
) {}
