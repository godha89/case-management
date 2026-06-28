package com.casemanagement.entity;

import com.casemanagement.enums.CaseStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "cases")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "case_id")
    private Long caseId;

    @Column(name = "case_number", nullable = false, unique = true, length = 64)
    private String caseNumber;

    @Column(name = "customer_id", nullable = false, length = 64)
    private String customerId;

    @Column(name = "journey_name", nullable = false, length = 128)
    private String journeyName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private CaseStatus status;

    /**
     * Arbitrary JSON payload from the caller. Stored as JSONB so it is
     * indexable and queryable in Postgres; treated as opaque in Java.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "case_request", columnDefinition = "jsonb")
    private Map<String, Object> caseRequest;

    @Column(name = "retry_count", nullable = false)
    @Builder.Default
    private Integer retryCount = 0;

    /**
     * Journey-specific extras that don't yet warrant their own column.
     * Promote to a real column once they need to be queried/indexed.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    /**
     * Stored to support idempotent creation.
     * Clients pass X-Idempotency-Key; subsequent calls with the same key
     * return the original case rather than creating a duplicate.
     */
    @Column(name = "idempotency_key", unique = true, length = 255)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    /**
     * Optimistic lock counter — incremented on every UPDATE.
     * If two scheduler nodes race to update the same row the second one
     * will get an OptimisticLockException and can safely skip the case.
     */
    @Version
    @Column(name = "version", nullable = false)
    private Integer version;

    // ── Relationships ───────────────────────────────────────────────────────

    @OneToMany(mappedBy = "caseEntity", cascade = CascadeType.ALL,
               orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    private List<CaseRepairReason> repairReasons = new ArrayList<>();

    @OneToMany(mappedBy = "caseEntity", cascade = CascadeType.ALL,
               orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    private List<CaseReplayHistory> replayHistory = new ArrayList<>();

    // ── Lifecycle callbacks ─────────────────────────────────────────────────

    @PrePersist
    void onInsert() {
        var now = OffsetDateTime.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
        if (this.status    == null) this.status    = CaseStatus.CREATED;
        if (this.retryCount == null) this.retryCount = 0;
    }

    // updated_at is also maintained by the DB trigger trg_set_updated_at,
    // but setting it here too makes in-memory state consistent before flush.
    @PreUpdate
    void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    public void addRepairReason(CaseRepairReason reason) {
        reason.setCaseEntity(this);
        this.repairReasons.add(reason);
    }

    public void addReplayHistory(CaseReplayHistory entry) {
        entry.setCaseEntity(this);
        this.replayHistory.add(entry);
    }
}
