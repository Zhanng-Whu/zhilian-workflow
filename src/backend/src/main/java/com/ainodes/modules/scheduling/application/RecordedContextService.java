package com.ainodes.modules.scheduling.application;

import com.ainodes.modules.scheduling.infrastructure.persistence.ContextSnapshotRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads execution evidence only; it has no dependency on model or file-writing services. */
@Service
public class RecordedContextService {
    private final NodeRepository nodes;
    private final ContextSnapshotRepository snapshots;
    public RecordedContextService(NodeRepository nodes, ContextSnapshotRepository snapshots) {
        this.nodes=nodes; this.snapshots=snapshots;
    }
    @Transactional(readOnly=true)
    public Map<String,Object> read(String nodeId, String runId) {
        if (!nodes.existsById(nodeId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在或无权访问");
        var snapshot=runId==null || runId.isBlank()
            ? snapshots.findFirstByNodeIdOrderByCreatedAtDesc(nodeId)
            : snapshots.findFirstByNodeIdAndRunIdOrderByCreatedAtDesc(nodeId,runId);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("source","RECORDED_RUN_START"); result.put("available",snapshot.isPresent());
        result.put("nodeId",nodeId);
        snapshot.ifPresent(s -> {
            result.put("snapshotId",s.getId()); result.put("runId",s.getRunId()); result.put("taskId",s.getTaskId());
            result.put("createdAt",s.getCreatedAt()); result.put("recordedContent",s.getContent());
            result.put("messageCount",s.getMessageCount()); result.put("estimatedTokens",s.getEstimatedTokens());
        });
        return result;
    }
}
