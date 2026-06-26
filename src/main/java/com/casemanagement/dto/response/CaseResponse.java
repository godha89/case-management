package com.casemanagement.dto.response;

import com.casemanagement.enums.CaseStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Outbound representation of a case record.
 * Repair reasons are embedded so callers get full context in one call.
 */
public record CaseResponse(
    Long caseId,
    String caseNumber,
    String customerId,
    String journeyName,
    CaseStatus status,
    Map<String, Object> caseRequest,
    Integer retryCount,
    Map<String, Object> metadata,
    List<RepairReasonDto> repairReasons,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    OffsetDateTime completedAt,
    Integer version
) {
    public record RepairReasonDto(
        Long reasonId,
        String reasonCode,
        String repairNotes,
        OffsetDateTime createdAt
    ) {}
}
