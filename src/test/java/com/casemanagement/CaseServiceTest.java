package com.casemanagement;

import com.casemanagement.dto.request.CreateCaseRequest;
import com.casemanagement.dto.request.UpdateCaseStatusRequest;
import com.casemanagement.dto.response.CaseResponse;
import com.casemanagement.entity.CaseEntity;
import com.casemanagement.enums.CaseStatus;
import com.casemanagement.exception.CaseNotFoundException;
import com.casemanagement.exception.InvalidStatusTransitionException;
import com.casemanagement.repository.CaseRepository;
import com.casemanagement.service.impl.CaseServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CaseServiceTest {

    @Mock  CaseRepository caseRepository;
    @InjectMocks CaseServiceImpl service;

    private CaseEntity sampleCase;

    @BeforeEach
    void setUp() {
        sampleCase = CaseEntity.builder()
            .caseId(1L)
            .caseNumber("CASE-ABCD1234")
            .customerId("CUST-001")
            .journeyName("LOAN_APPLICATION")
            .status(CaseStatus.CREATED)
            .retryCount(0)
            .version(1)
            .createdAt(OffsetDateTime.now())
            .updatedAt(OffsetDateTime.now())
            .build();
    }

    // ── Create ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("createCase: returns existing case on duplicate idempotency key")
    void createCase_idempotencyKeyHit_returnsExisting() {
        when(caseRepository.findByIdempotencyKey("idem-key-1"))
            .thenReturn(Optional.of(sampleCase));

        CaseResponse result = service.createCase("idem-key-1",
            new CreateCaseRequest("CUST-001", "LOAN_APPLICATION", Map.of("ref", "X"), null));

        assertThat(result.caseId()).isEqualTo(1L);
        verify(caseRepository, never()).save(any());
    }

    @Test
    @DisplayName("createCase: persists new case when no idempotency key match")
    void createCase_newCase_persisted() {
        when(caseRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
        when(caseRepository.save(any())).thenReturn(sampleCase);

        CaseResponse result = service.createCase("idem-key-new",
            new CreateCaseRequest("CUST-001", "LOAN_APPLICATION", Map.of("ref", "Y"), null));

        assertThat(result.customerId()).isEqualTo("CUST-001");
        verify(caseRepository).save(any(CaseEntity.class));
    }

    // ── Update status ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("updateCaseStatus: CREATED → IN_PROGRESS is valid")
    void updateStatus_createdToInProgress_succeeds() {
        when(caseRepository.findByIdWithLock(1L)).thenReturn(Optional.of(sampleCase));
        when(caseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CaseResponse result = service.updateCaseStatus(1L,
            new UpdateCaseStatusRequest("CUST-001", "LOAN_APPLICATION",
                CaseStatus.IN_PROGRESS, null, null, 0));

        assertThat(result.status()).isEqualTo(CaseStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("updateCaseStatus: REPAIR requires failureReason")
    void updateStatus_repairWithoutReason_throws() {
        sampleCase.setStatus(CaseStatus.IN_PROGRESS);
        when(caseRepository.findByIdWithLock(1L)).thenReturn(Optional.of(sampleCase));

        assertThatThrownBy(() -> service.updateCaseStatus(1L,
            new UpdateCaseStatusRequest("CUST-001", "LOAN_APPLICATION",
                CaseStatus.REPAIR, null, null, 0)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("failureReason");
    }

    @Test
    @DisplayName("updateCaseStatus: SUCCESS → REPAIR is an invalid transition")
    void updateStatus_successToRepair_throws() {
        sampleCase.setStatus(CaseStatus.SUCCESS);
        when(caseRepository.findByIdWithLock(1L)).thenReturn(Optional.of(sampleCase));

        assertThatThrownBy(() -> service.updateCaseStatus(1L,
            new UpdateCaseStatusRequest("CUST-001", "LOAN_APPLICATION",
                CaseStatus.REPAIR, "SOME_ERR", null, 0)))
            .isInstanceOf(InvalidStatusTransitionException.class);
    }

    @Test
    @DisplayName("updateCaseStatus: stale retry count is silently ignored (idempotent)")
    void updateStatus_staleRetryCount_returnsCurrentState() {
        sampleCase.setStatus(CaseStatus.IN_PROGRESS);
        sampleCase.setRetryCount(3);
        when(caseRepository.findByIdWithLock(1L)).thenReturn(Optional.of(sampleCase));

        // Caller thinks retryCount is 1 but DB is at 3 → stale, ignore
        CaseResponse result = service.updateCaseStatus(1L,
            new UpdateCaseStatusRequest("CUST-001", "LOAN_APPLICATION",
                CaseStatus.REPAIR, "TIMEOUT", null, 1));

        assertThat(result.status()).isEqualTo(CaseStatus.IN_PROGRESS);
        verify(caseRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateCaseStatus: cross-customer access is rejected")
    void updateStatus_wrongCustomer_throws() {
        when(caseRepository.findByIdWithLock(1L)).thenReturn(Optional.of(sampleCase));

        assertThatThrownBy(() -> service.updateCaseStatus(1L,
            new UpdateCaseStatusRequest("CUST-EVIL", "LOAN_APPLICATION",
                CaseStatus.SUCCESS, null, null, 0)))
            .isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("getCase: throws CaseNotFoundException for unknown ID")
    void getCase_notFound_throws() {
        when(caseRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getCase(99L))
            .isInstanceOf(CaseNotFoundException.class);
    }

    // ── Scheduler claim ───────────────────────────────────────────────────────

    @Test
    @DisplayName("claimCasesForProcessing: skips case when compareAndSet returns 0 rows")
    void claim_raceCondition_skipsCase() {
        CaseEntity repairCase = CaseEntity.builder()
            .caseId(5L).status(CaseStatus.REPAIR).version(2)
            .customerId("C").journeyName("J").caseNumber("CASE-X")
            .retryCount(1).createdAt(OffsetDateTime.now()).updatedAt(OffsetDateTime.now())
            .build();

        when(caseRepository.claimRepairableCases(10)).thenReturn(List.of(repairCase));
        // Another node already updated the row — compareAndSet returns 0
        when(caseRepository.compareAndSetStatus(5L, CaseStatus.IN_PROGRESS,
                CaseStatus.REPAIR, 2)).thenReturn(0);

        List<CaseResponse> claimed = service.claimCasesForProcessing("node-A", 10);

        assertThat(claimed).isEmpty();
    }
}
