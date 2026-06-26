package com.casemanagement.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * One case can accumulate multiple repair reasons over its lifetime —
 * each failed replay attempt may produce a different reason code.
 */
@Entity
@Table(name = "case_repair_reasons")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CaseRepairReason {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "reason_id")
    private Long reasonId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "case_id", nullable = false)
    private CaseEntity caseEntity;

    /** Short, machine-readable code e.g. "DOWNSTREAM_TIMEOUT", "VALIDATION_FAILED" */
    @Column(name = "reason_code", nullable = false, length = 128)
    private String reasonCode;

    /** Free-text detail supplied by the caller (optional). */
    @Column(name = "repair_notes", columnDefinition = "TEXT")
    private String repairNotes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    void onInsert() {
        if (this.createdAt == null) this.createdAt = OffsetDateTime.now();
    }
}
