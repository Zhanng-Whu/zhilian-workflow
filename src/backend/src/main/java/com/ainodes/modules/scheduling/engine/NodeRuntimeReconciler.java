package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.topology.application.NodeService;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.platform.tenancy.WorkspaceContext;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@Service
public class NodeRuntimeReconciler {
    private final NodeRepository nodes; private final NodeService service;
    private final RedisNodeLockService locks; private final JdbcTemplate jdbc;
    public NodeRuntimeReconciler(NodeRepository nodes,NodeService service,RedisNodeLockService locks,JdbcTemplate jdbc){this.nodes=nodes;this.service=service;this.locks=locks;this.jdbc=jdbc;}
    @Scheduled(fixedDelayString="${execution.status-reconcile-ms:3000}")
    @com.ainodes.platform.tenancy.WorkspaceScheduled
    public void reconcile() {
        for(Node node:nodes.findAll()) {
            if(node.getType()!=NodeType.AI)continue;
            try(var lease=locks.tryAcquire(node.getId())) {
                if(lease==null)continue; // Another task is genuinely executing on this node.
                String space=WorkspaceContext.requireWorkspaceId();
                jdbc.update("UPDATE execution_runs SET status='INTERRUPTED',finished_at=now(),error_message='运行租约已失效；恢复前需核对操作结果' WHERE workspace_id=? AND node_id=? AND finished_at IS NULL",space,node.getId());
                jdbc.update("UPDATE execution_attempts a SET status=CASE WHEN t.status='CANCELLED' THEN 'CANCELLED' WHEN t.instruction_revision<>a.instruction_revision THEN 'SUPERSEDED' ELSE 'UNKNOWN' END,finished_at=now(),error_code='LEASE_LOST' FROM work_tasks t WHERE a.workspace_id=? AND a.node_id=? AND a.finished_at IS NULL AND t.id=a.task_id AND t.workspace_id=a.workspace_id",space,node.getId());
                Integer open=jdbc.queryForObject("SELECT count(*) FROM human_requests h JOIN work_tasks t ON t.id=h.task_id AND t.workspace_id=h.workspace_id WHERE h.workspace_id=? AND h.requester_node_id=? AND h.status='OPEN' AND t.status NOT IN ('DONE','FAILED','CANCELLED')",Integer.class,space,node.getId());
                NodeStatus next=open!=null && open>0 ? NodeStatus.WAITING_INPUT : NodeStatus.IDLE;
                if(node.getStatus()==NodeStatus.ERROR && next==NodeStatus.IDLE)continue;
                if(node.getStatus()!=next)service.updateStatus(node.getId(),next);
            }
        }
    }
}
