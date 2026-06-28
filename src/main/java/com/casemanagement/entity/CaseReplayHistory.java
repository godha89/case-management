package com.casemanagement.entity;

import com.casemanagement.enums.CaseStatus;
import com.casemanagement.enums.ReplayOutcome;
import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * Records every scheduler claim and its outcome.
 * Created by the application (not a trigger) when a case is claimed for replay.
 */
@Entity
@Table(name = "case_replay_history")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CaseReplayHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "replay_id")
    private Long replayId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "case_id", nullable = false)
    private CaseEntity caseEntity;

    /** Monotonically increasing per case; retry_count at claim time + 1. */
    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "pre_replay_status", nullable = false, length = 32)
    private CaseStatus preReplayStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 32)
    @Builder.Default
    private ReplayOutcome outcome = ReplayOutcome.IN_PROGRESS;

    @Column(name = "error_detail", columnDefinition = "TEXT")
    private String errorDetail;

    /** Identifies which scheduler node/cluster triggered this attempt. */
    @Column(name = "triggered_by", length = 128)
    private String triggeredBy;

    @Column(name = "triggered_at", nullable = false, updatable = false)
    private OffsetDateTime triggeredAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @PrePersist
    void onInsert() {
        if (this.triggeredAt == null) this.triggeredAt = OffsetDateTime.now();
    }
}
