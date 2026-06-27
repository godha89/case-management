package com.casemanagement.repository;

import com.casemanagement.entity.CaseEntity;
import com.casemanagement.enums.CaseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CaseRepository extends JpaRepository<CaseEntity, Long> {

    Optional<CaseEntity> findByCaseNumber(String caseNumber);

    Optional<CaseEntity> findByIdempotencyKey(String idempotencyKey);

    List<CaseEntity> findByCustomerIdAndStatus(String customerId, CaseStatus status);

    // ── Scheduler: claim REPAIR cases without colliding with other nodes ─────
    //
    // SKIP LOCKED means rows already locked by another transaction are skipped
    // rather than causing the query to block. Combined with @Version (optimistic
    // locking) on the entity this gives two layers of duplicate-processing
    // protection across multiple scheduler cluster nodes.
    @Query(value = """
        SELECT * FROM cases
        WHERE status = 'REPAIR'
        ORDER BY updated_at ASC
        FOR UPDATE SKIP LOCKED
        LIMIT :limit
        """, nativeQuery = true)
    List<CaseEntity> claimRepairableCases(@Param("limit") int limit);

    // ── Optimistic update: only proceeds if version and status still match ───
    @Modifying
    @Query("""
        UPDATE CaseEntity c
        SET c.status = :newStatus,
            c.version = c.version + 1,
            c.updatedAt = CURRENT_TIMESTAMP
        WHERE c.caseId = :caseId
          AND c.version = :expectedVersion
          AND c.status = :expectedStatus
        """)
    int compareAndSetStatus(
        @Param("caseId")          Long caseId,
        @Param("newStatus")       CaseStatus newStatus,
        @Param("expectedStatus")  CaseStatus expectedStatus,
        @Param("expectedVersion") int expectedVersion
    );

    // ── Fetch with pessimistic write lock (used in update status flow) ───────
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CaseEntity c WHERE c.caseId = :caseId")
    Optional<CaseEntity> findByIdWithLock(@Param("caseId") Long caseId);
}

    // Used by MetricsConfig gauge — must be fast (hits idx_cases_status_replayable)
    long countByStatus(CaseStatus status);
