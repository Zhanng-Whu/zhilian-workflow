package com.ainodes.modules.scheduling.infrastructure.persistence;
import com.ainodes.modules.scheduling.domain.TaskRevision;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
public interface TaskRevisionRepository extends JpaRepository<TaskRevision,String> {
    List<TaskRevision> findByTaskIdOrderByRevisionDesc(String taskId);
}
