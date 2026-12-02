package com.ainodes.platform.tenancy;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.scheduling.domain.WorkTask;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.Objects;
@Service
public class TaskControlAuthorization {
    private final WorkspaceAccessService access; private final NodeRepository nodes;
    public TaskControlAuthorization(WorkspaceAccessService access,NodeRepository nodes){this.access=access;this.nodes=nodes;}
    public void requireNode(Node node){if(any())return;ownPermission();if(!Objects.equals(node.getOwnerAccountId(),WorkspaceContext.accountId()))deny();}
    public void requireTask(WorkTask task){if(any())return;ownPermission();if(!owns(task.getOriginNodeId())&&!owns(task.getCurrentNodeId()))deny();}
    public void requireRevision(WorkTask task){
        access.requireCapability(WorkspaceContext.requireWorkspaceId(),WorkspaceContext.accountId(),"task.run");
        if(!any()&&!owns(task.getOriginNodeId()))deny();
    }
    public void requireAll(){access.requireCapability(WorkspaceContext.requireWorkspaceId(),WorkspaceContext.accountId(),"task.stop.any");}
    private boolean any(){return access.hasCapability(WorkspaceContext.requireWorkspaceId(),WorkspaceContext.accountId(),"task.stop.any");}
    private void ownPermission(){access.requireCapability(WorkspaceContext.requireWorkspaceId(),WorkspaceContext.accountId(),"task.stop.own");}
    private boolean owns(String id){return id!=null&&nodes.findById(id).map(n->Objects.equals(n.getOwnerAccountId(),WorkspaceContext.accountId())).orElse(false);}
    private void deny(){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有控制此任务或节点的权限");}
}
