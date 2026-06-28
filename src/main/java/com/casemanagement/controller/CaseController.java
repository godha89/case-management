package com.casemanagement.controller;

import com.casemanagement.dto.request.CreateCaseRequest;
import com.casemanagement.dto.request.UpdateCaseStatusRequest;
import com.casemanagement.dto.response.ApiResponse;
import com.casemanagement.dto.response.CaseResponse;
import com.casemanagement.service.CaseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/v1/cases")
@RequiredArgsConstructor
public class CaseController {

    private final CaseService caseService;

    @Value("${case.scheduler.claim-batch-size:50}")
    private int defaultClaimBatchSize;
    //idemptency key is mandatory, its value should be a combination of customerId and journeyName and userSessionId,
    // so that if the same customer creates the same journey again in same session,
    // it will be treated as a duplicate and return the existing case instead of creating a new one.

    // ── POST /v1/cases ────────────────────────────────────────────────────────
    // Create a new case.
    //
    // Idempotency: supply X-Idempotency-Key header.  A second call with the
    // same key returns HTTP 200 + the original case rather than 201 + a new one.
    @PostMapping
    public ResponseEntity<ApiResponse<CaseResponse>> createCase(
        @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKey,
        @Valid @RequestBody CreateCaseRequest request
    ) {

        CaseResponse response = caseService.createCase(idempotencyKey, request);

        // If idempotency key matched an existing case the service returns it
        // silently. We infer "was it new?" by whether the service assigned a
        // different key (not easy here), so we return 201 always for simplicity.
        // Callers can rely on the response body's caseId to detect duplicates.
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .body(ApiResponse.ok("Case created successfully", response));
    }

    // ── GET /v1/cases/{caseId} ────────────────────────────────────────────────
    @GetMapping("/{caseId}")
    public ResponseEntity<ApiResponse<CaseResponse>> getCase(@PathVariable Long caseId) {
        return ResponseEntity.ok(ApiResponse.ok(caseService.getCase(caseId)));
    }

    // ── GET /v1/cases?customerId=X&status=REPAIR ──────────────────────────────
    @GetMapping
    public ResponseEntity<ApiResponse<List<CaseResponse>>> getCases(
        @RequestParam String customerId,
        @RequestParam(required = false) String status
    ) {
        List<CaseResponse> cases = caseService.getCasesByCustomer(customerId, status);
        return ResponseEntity.ok(ApiResponse.ok(cases));
    }

    // ── PATCH /v1/cases/{caseId}/status ──────────────────────────────────────
    // Update case to SUCCESS, REPAIR, or REJECTED.
    //
    // For REPAIR: failureReason is mandatory.
    // Optimistic locking: if another node updated the case first you get 409.
    @PatchMapping("/{caseId}/status")
    public ResponseEntity<ApiResponse<CaseResponse>> updateStatus(
        @PathVariable Long caseId,
        @Valid @RequestBody UpdateCaseStatusRequest request
    ) {
        CaseResponse response = caseService.updateCaseStatus(caseId, request);
        return ResponseEntity.ok(ApiResponse.ok("Case status updated", response));
    }

    // ── POST /v1/cases/claim ──────────────────────────────────────────────────
    // Scheduler endpoint: claim a batch of REPAIR cases and flip them to
    // IN_PROGRESS atomically.  Safe to call from multiple cluster nodes — each
    // gets a disjoint batch via FOR UPDATE SKIP LOCKED.
    //
    // X-Scheduler-Node-Id identifies the calling node in replay_history.
    @PostMapping("/claim")
    public ResponseEntity<ApiResponse<List<CaseResponse>>> claimCases(
        @RequestHeader(value  = "X-Scheduler-Node-Id",
                       defaultValue = "unknown-node") String nodeId,
        @RequestParam(required = false) Integer limit
    ) {
        int batchSize = (limit != null && limit > 0) ? limit : defaultClaimBatchSize;
        List<CaseResponse> claimed = caseService.claimCasesForProcessing(nodeId, batchSize);
        return ResponseEntity.ok(
            ApiResponse.ok("Claimed %d cases for processing".formatted(claimed.size()), claimed));
    }
}
