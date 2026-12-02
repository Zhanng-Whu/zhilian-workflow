package com.ainodes.modules.humaninteraction.infrastructure.persistence;

import com.ainodes.modules.humaninteraction.domain.HumanRequest;
import com.ainodes.modules.humaninteraction.domain.HumanRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface HumanRequestRepository extends JpaRepository<HumanRequest, String> {
    @org.springframework.data.jpa.repository.Query("select h.taskId from HumanRequest h where h.id=:id")
    java.util.Optional<String> findTaskIdByRequestId(@org.springframework.data.repository.query.Param("id") String id);

    List<HumanRequest> findByTargetHumanNodeIdOrderByCreatedAtDesc(String targetHumanNodeId);
    List<HumanRequest> findByAssigneeAccountIdOrderByCreatedAtDesc(String assigneeAccountId);
    List<HumanRequest> findByTaskIdAndStatusInOrderByCreatedAtDesc(
        String taskId, Collection<HumanRequestStatus> statuses);
    boolean existsByTaskIdAndRequesterNodeIdAndStatusIn(
        String taskId, String requesterNodeId, Collection<HumanRequestStatus> statuses);
}
