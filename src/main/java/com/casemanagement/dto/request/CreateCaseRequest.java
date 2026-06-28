// ─── CreateCaseRequest.java ───────────────────────────────────────────────────
package com.casemanagement.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

/**
 * Payload for POST /v1/cases
 *
 * The X-Idempotency-Key header is read separately in the controller.
 */
public record CreateCaseRequest(

    @NotBlank(message = "customerId is required")
    String customerId,

    @NotBlank(message = "journeyName is required")
    String journeyName,

    /** Arbitrary domain payload — stored as JSONB, opaque to this service. */
    @NotNull(message = "caseRequest body is required")
    Map<String, Object> caseRequest,

    /** Optional journey-specific extras (not queried by this service). */
    Map<String, Object> metadata
) {}
