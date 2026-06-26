package com.casemanagement.exception;

import com.casemanagement.enums.CaseStatus;

public class InvalidStatusTransitionException extends RuntimeException {
    public InvalidStatusTransitionException(CaseStatus from, CaseStatus to) {
        super("Invalid status transition: %s → %s".formatted(from, to));
    }
}
