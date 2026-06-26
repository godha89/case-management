package com.casemanagement.repository;

import com.casemanagement.entity.CaseReplayHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CaseReplayHistoryRepository extends JpaRepository<CaseReplayHistory, Long> {
    List<CaseReplayHistory> findByCaseEntityCaseIdOrderByTriggeredAtDesc(Long caseId);
    int countByCaseEntityCaseId(Long caseId);
}
