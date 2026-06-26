package com.casemanagement.service;

import com.casemanagement.dto.request.CreateCaseRequest;
import com.casemanagement.dto.request.UpdateCaseStatusRequest;
import com.casemanagement.dto.response.CaseResponse;

import java.util.List;

public interface CaseService {

    /**
     * Creates a new case.
     *
     * @param idempotencyKey optional value from X-Idempotency-Key header;
     *                       if a case with this key already exists the existing
     *                       case is returned (HTTP 200) instead of creating a duplicate.
     * @param request        creation payload
     * @return the created (or existing) case
     */
    CaseResponse createCase(String idempotencyKey, CreateCaseRequest request);

    /**
     * Retrieves a case by its surrogate ID.
     */
    CaseResponse getCase(Long caseId);

    /**
     * Updates case status to SUCCESS, REPAIR, or REJECTED.
     *
     * When status = REPAIR a new {@code CaseRepairReason} row is appended and
     * retry_count is incremented.  When status = SUCCESS completed_at is set.
     *
     * Optimistic locking prevents concurrent updates from silently overwriting
     * each other; callers receive a 409 if their version is stale.
     */
    CaseResponse updateCaseStatus(Long caseId, UpdateCaseStatusRequest request);

    /**
     * Scheduler endpoint: atomically claim up to {@code limit} REPAIR cases
     * by flipping their status to IN_PROGRESS using FOR UPDATE SKIP LOCKED.
     *
     * Safe to call from multiple JVM instances simultaneously — each instance
     * will claim a disjoint set of cases.
     *
     * @param schedulerNodeId identifies the calling scheduler instance (logged
     *                        in case_replay_history.triggered_by)
     * @param limit           maximum number of cases to claim in one batch
     */
    List<CaseResponse> claimCasesForProcessing(String schedulerNodeId, int limit);

    /**
     * Lists cases for a given customer, optionally filtered by status.
     */
    List<CaseResponse> getCasesByCustomer(String customerId, String status);
}
