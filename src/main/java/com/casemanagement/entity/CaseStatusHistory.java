package com.casemanagement.entity;

import com.casemanagement.enums.CaseStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * Append-only audit log of every status transition.
 * Rows are inserted automatically by the DB trigger trg_log_status_change
 * so no application code can accidentally skip the audit trail.
 * This entity is read-only from the application perspective.
 */
@Entity
@Table(name = "case_status_history")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CaseStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "history_id")
    private Long historyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "case_id", nullable = false)
    private CaseEntity caseEntity;

    @Enumerated(EnumType.STRING)
    @Column(name = "old_status", length = 32)
    private CaseStatus oldStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 32)
    private CaseStatus newStatus;

    @Column(name = "changed_by", length = 128)
    private String changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private OffsetDateTime changedAt;
}
