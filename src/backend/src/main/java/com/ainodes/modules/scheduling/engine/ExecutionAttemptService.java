package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.scheduling.application.TaskInstructionService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Durable budgets belong to a task revision and trigger, never a transport event ID.
 * No prompt, credentials, provider body or private reasoning is stored here. */
@Service
public class ExecutionAttemptService {
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private com.ainodes.platform.configuration.DynamicRuntimeConfigService dynamicConfig;
    @Value("${execution.budget.step-runs:3}") private int stepRuns = 3;
    @Value("${execution.budget.task-runs:20}") private int taskRuns = 20;
    @Value("${execution.budget.model-requests:32}") private int modelRequests = 32;
    @Value("${execution.budget.model-tokens:1000000}") private long modelTokens = 1000000;
    @Value("${execution.budget.provider-ms:1800000}") private long providerMs = 1800000;
    public ExecutionAttemptService(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Value("${ai.provider.timeout-ms:300000}") private long requestTimeoutMs = 300000;
    public static class Exhausted extends RuntimeException {
        public Exhausted(String reason) { super(reason); }
    }

    @Transactional
    public String begin(String taskId, int revision, String nodeId, String triggerId,
                        String runId, String kind, long tokens) {
        if (taskId == null) return null;
        String space=WorkspaceContext.requireWorkspaceId();
        var tasks=jdbc.queryForList("SELECT status,instruction_revision FROM work_tasks WHERE workspace_id=? AND id=? FOR UPDATE",space,taskId);
        if(tasks.isEmpty() || ((Number)tasks.get(0).get("instruction_revision")).intValue()!=revision
                || Set.of("DONE","FAILED","CANCELLED").contains(tasks.get(0).get("status"))) throw new TaskInstructionService.StaleRevision();
        String trigger=triggerId == null ? "manual" : triggerId;
        var rows=jdbc.queryForList("SELECT kind,status,node_id,trigger_message_id,reserved_tokens,provider_ms FROM execution_attempts WHERE workspace_id=? AND task_id=? AND instruction_revision=?",space,taskId,revision);
        long runs=rows.stream().filter(v->"RUN".equals(v.get("kind"))).count();
        var steps=rows.stream().filter(v->"RUN".equals(v.get("kind")) && nodeId.equals(v.get("node_id")) && trigger.equals(v.get("trigger_message_id"))).toList();
        if (kind.equals("RUN")) {
            // Acquired node lease proves the previous worker lost its execution right.
            // Its last tool outcome may be unknown; never blindly replay side effects after a crash.
            if(steps.stream().anyMatch(v->Set.of("RUNNING","UNKNOWN").contains(v.get("status"))))
                throw new Exhausted("上次运行中断，操作结果需要人工核对；系统不会自动重放工具");
            if(runs>=Math.max(1,taskRuns) || steps.size()>=Math.max(1,stepRuns))
                throw new Exhausted("任务或逻辑步骤的恢复次数已达上限，请核对记录后重新发起");
        } else {
            var requests=rows.stream().filter(v->"MODEL".equals(v.get("kind"))).toList();
            long used=requests.stream().mapToLong(v->((Number)v.get("reserved_tokens")).longValue()).sum();
            long requestBudget=dynamicConfig==null?requestTimeoutMs:dynamicConfig.current().apiTimeoutMs();
            long elapsed=requests.stream().mapToLong(v->((Number)v.get("provider_ms")).longValue()).sum();
            if(requests.size()>=Math.max(1,modelRequests) || tokens>Math.max(1,modelTokens)-used || Math.max(1000,requestBudget)>Math.max(1,providerMs)-elapsed)
                throw new Exhausted("本次任务修订的模型请求、用量或等待预算已用尽，请核对记录后重新发起");
        }
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO execution_attempts(id,workspace_id,task_id,instruction_revision,node_id,trigger_message_id,run_id,kind,status,reserved_tokens,provider_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
            id,space,taskId,revision,nodeId,trigger,runId,kind,"RUNNING",Math.max(0,tokens),kind.equals("MODEL")?Math.max(1000,dynamicConfig==null?requestTimeoutMs:dynamicConfig.current().apiTimeoutMs()):0);
        return id;
    }
    public void linkEvent(String id,String eventId) {
        if(id!=null)jdbc.update("UPDATE execution_attempts SET event_id=? WHERE id=? AND workspace_id=?",eventId,id,WorkspaceContext.requireWorkspaceId());
    }
    public void finish(String id,String status,long elapsed,Long actualTokens,String code) {
        if(id==null)return;
        jdbc.update("UPDATE execution_attempts a SET status=CASE WHEN a.kind='RUN' AND t.instruction_revision<>a.instruction_revision THEN 'SUPERSEDED' WHEN a.kind='RUN' AND t.status='CANCELLED' THEN 'CANCELLED' ELSE ? END,provider_ms=?,reserved_tokens=COALESCE(?,reserved_tokens),error_code=?,finished_at=now() FROM work_tasks t WHERE a.id=? AND a.workspace_id=? AND a.finished_at IS NULL AND t.id=a.task_id AND t.workspace_id=a.workspace_id",
            status,Math.max(0,elapsed),actualTokens,code,id,WorkspaceContext.requireWorkspaceId());
    }
    public Map<String,List<Map<String,Object>>> historyForTasks(Collection<String> taskIds) {
        if (taskIds.isEmpty()) return Map.of();
        List<Object> parameters = new ArrayList<>(); parameters.add(WorkspaceContext.requireWorkspaceId()); parameters.addAll(taskIds);
        String slots = String.join(",", Collections.nCopies(taskIds.size(), "?"));
        var rows = jdbc.queryForList("SELECT task_id,id,event_id,instruction_revision,node_id,trigger_message_id,run_id,kind,status,reserved_tokens,provider_ms,started_at,finished_at,error_code FROM execution_attempts WHERE workspace_id=? AND task_id IN (" + slots + ") ORDER BY started_at,id", parameters.toArray());
        Map<String,List<Map<String,Object>>> result = new LinkedHashMap<>();
        for (var row : rows) {
            String task = Objects.toString(row.get("task_id"));
            Map<String,Object> view = new LinkedHashMap<>(row); view.remove("task_id");
            result.computeIfAbsent(task, ignored -> new ArrayList<>()).add(view);
        }
        return result;
    }

    public List<Map<String,Object>> history(String taskId) {
        return jdbc.queryForList("SELECT id,event_id,instruction_revision,node_id,trigger_message_id,run_id,kind,status,reserved_tokens,provider_ms,started_at,finished_at,error_code FROM execution_attempts WHERE workspace_id=? AND task_id=? ORDER BY started_at,id",
            WorkspaceContext.requireWorkspaceId(),taskId);
    }
}
