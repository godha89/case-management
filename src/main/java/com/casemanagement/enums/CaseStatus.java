package com.casemanagement.enums;

/**
 * Valid lifecycle states for a case.
 *
 * Allowed transitions:
 *   CREATED      → IN_PROGRESS  (scheduler claims it)
 *   IN_PROGRESS  → SUCCESS      (completed cleanly)
 *   IN_PROGRESS  → REPAIR       (failed, eligible for retry)
 *   IN_PROGRESS  → REJECTED     (permanently failed, no retry)
 *   REPAIR       → IN_PROGRESS  (scheduler reclaims for retry)
 */
public enum CaseStatus {

    CREATED,
    IN_PROGRESS,
    REPAIR,
    SUCCESS,
    REJECTED;

    /**
     * Validates whether a transition from {@code current} to {@code next} is permitted.
     */
    public static boolean isValidTransition(CaseStatus current, CaseStatus next) {
        return switch (current) {
            case CREATED     -> next == IN_PROGRESS;
            case IN_PROGRESS -> next == SUCCESS || next == REPAIR || next == REJECTED;
            case REPAIR      -> next == IN_PROGRESS;
            case SUCCESS, REJECTED -> false;   // terminal states
        };
    }
}
