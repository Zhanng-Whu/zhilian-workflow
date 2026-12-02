package com.ainodes.modules.scheduling.application;

import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.*;
import com.ainodes.modules.scheduling.engine.*;
import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.humaninteraction.application.HumanRequestService;
import com.ainodes.platform.tenancy.TaskControlAuthorization;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;

@Service
public class TaskRevisionService {
    private final WorkTaskRepository tasks;
    private final TaskAssignmentRepository assignments;
    private final MessageRepository messages;
    private final TaskInstructionService instructions;
    private final MemoryRuntimeService memory;
    private final MessageService delivery;
    private final TaskWaitService waits;
    private final HumanRequestService humans;
    private final TaskControlAuthorization control;
    public TaskRevisionService(WorkTaskRepository tasks, TaskAssignmentRepository assignments, MessageRepository messages,
            TaskInstructionService instructions, MemoryRuntimeService memory, MessageService delivery,
            TaskWaitService waits, HumanRequestService humans, TaskControlAuthorization control) {
        this.tasks=tasks;this.assignments=assignments;this.messages=messages;this.instructions=instructions;
        this.memory=memory;this.delivery=delivery;this.waits=waits;this.humans=humans;this.control=control;
    }
    public record RevisionRequest(int expectedRevision, String instruction, String reason, TaskContractPolicy.Options options) {}

    @Transactional
    public Message start(String origin, String target, String raw, TaskContractPolicy.Options options, List<String> attachments) {
        WorkTask task=memory.createAuthorizedTask(origin,target,raw,options);
        return delivery.createMessage(origin,target,raw,MessageType.CHAT,attachments,task.getId(),null,memory.summarize(raw,240));
    }
    @Transactional
    public Message discuss(String taskId,String origin,String target,String content) {
        WorkTask task=locked(taskId);control.requireRevision(task);
        if(task.getStatus().isTerminal())throw new ResponseStatusException(HttpStatus.CONFLICT,"任务已结束，请创建新任务");
        return delivery.createStructuredMessage(origin,target,content,MessageType.CHAT,List.of(),taskId,null,
            memory.summarize(content,240),MessageIntent.TASK_DISCUSSION,null,false,null,false);
    }
    @Transactional
    public Map<String,Object> revise(String taskId,RevisionRequest request) {
        WorkTask task=locked(taskId);control.requireRevision(task);
        if(task.getStatus().isTerminal())throw new ResponseStatusException(HttpStatus.CONFLICT,"任务已结束，不能修订或恢复执行");
        if(task.getInstructionRevision()!=request.expectedRevision())throw new ResponseStatusException(HttpStatus.CONFLICT,"任务要求已有新版本，请刷新后合并修改");
        instructions.configure(task,request.instruction(),request.options(),task.getInstructionRevision()+1);
        task.setStatus(TaskStatus.IN_PROGRESS);task.setCurrentNodeId(task.getCoordinatorNodeId());
        task.setSummary(memory.summarize(request.instruction(),800));task.setTitle(memory.summarize(request.instruction(),80));
        task.setCompletionDeliveryMessageId(null);task.setCompletionArtifacts(null);task.setCompletionEvidenceJson(null);task.setRemainingRisksJson(null);task.setCompletedAt(null);
        tasks.saveAndFlush(task);instructions.recordRevision(task,request.reason());
        Set<String> obsoleteNodes=new HashSet<>();
        assignments.findByTaskIdOrderByCreatedAtAsc(taskId).forEach(a->{
            if(a.getInstructionRevision()<task.getInstructionRevision()) {
                obsoleteNodes.add(a.getAssigneeNodeId());a.setStatus(AssignmentStatus.SUPERSEDED);assignments.save(a);
            }
        });
        messages.findByTaskIdOrderByCreatedAtAsc(taskId).forEach(m->{
            if(m.getInstructionRevision()<task.getInstructionRevision()){m.setProcessed(true);m.setExecutionRequired(false);messages.save(m);}
        });
        waits.cancelActiveForTask(taskId);humans.cancelOpenForTask(taskId);
        String content="任务要求已更新为 r"+task.getInstructionRevision()+"。旧版本执行、结果与审批已失效。完整要求：\n"+request.instruction();
        obsoleteNodes.remove(task.getCoordinatorNodeId());
        for(String node:obsoleteNodes) delivery.createStructuredMessage(task.getOriginNodeId(),node,content,MessageType.CHAT,List.of(),taskId,null,
            "旧任务要求已失效",MessageIntent.TASK_REVISION,null,false,null,false);
        delivery.createStructuredMessage(task.getOriginNodeId(),task.getCoordinatorNodeId(),content,MessageType.CHAT,List.of(),taskId,null,
            "按当前完整要求重新规划",MessageIntent.TASK_REVISION,null,false,null,true);
        return instructions.view(task);
    }
    private WorkTask locked(String taskId){return tasks.lockById(taskId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"任务不存在或无权访问"));}
}
