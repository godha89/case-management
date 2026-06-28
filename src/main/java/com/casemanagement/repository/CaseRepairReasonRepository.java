package com.casemanagement.repository;

import com.casemanagement.entity.CaseRepairReason;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CaseRepairReasonRepository extends JpaRepository<CaseRepairReason, Long> {
    List<CaseRepairReason> findByCaseEntityCaseIdOrderByCreatedAtDesc(Long caseId);
}
