package com.heliu.ai.meeting.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface MeetingRepository extends JpaRepository<MeetingEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MeetingEntity m where m.id = :id and m.workspaceId = :workspace")
    Optional<MeetingEntity> lockForConversion(String id, String workspace);

    List<MeetingEntity> findAllByWorkspaceIdOrderByCreatedAtDesc(String workspaceId);
    Optional<MeetingEntity> findByIdAndWorkspaceId(String id, String workspaceId);
}
