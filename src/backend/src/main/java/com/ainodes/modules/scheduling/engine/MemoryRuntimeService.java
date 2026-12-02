package com.ainodes.modules.scheduling.engine;

import com.ainodes.platform.configuration.DynamicRuntimeConfigService;
import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.collaboration.infrastructure.persistence.*;
import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.*;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.topology.infrastructure.persistence.*;
import com.ainodes.modules.workspace.application.WorkspaceService;
import com.ainodes.platform.security.CredentialRedactionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class MemoryRuntimeService {

    @Autowired
    private DynamicRuntimeConfigService dynamicConfig;

    private static final int MEMORY_LINE_LIMIT = 80;
    private static final int RECALL_LIMIT = 8;
    private static final String MEMORY_FILE = "memory/MEMORY.md";
    private static final String BRIEF_FILE = "memory/BRIEF.md";
    private static final String TASKS_FILE = "memory/TASKS.md";
    private static final String DECISIONS_FILE = "memory/DECISIONS.md";
    private static final String DEFAULT_MEMORY = """
        # MEMORY

        - 当前没有已固化的长期记忆。
        """;
    private static final String DEFAULT_BRIEF = """
        # BRIEF

        ## 当前定位
        - 暂无稳定项目/协作摘要。

        ## 正在推进
        - 暂无。

        ## 协作注意
        - AI-AI 消息只传任务、状态、产出、验收结论、阻塞和明确问题；不传客套确认。
        """;
    private static final String DEFAULT_TASKS = """
        # TASKS

        - 当前没有活动任务。
        """;
    private static final String DEFAULT_DECISIONS = """
        # DECISIONS

        - 当前没有关键决策。
        """;

    @Autowired private com.ainodes.modules.scheduling.application.TaskInstructionService instructions;
    @Autowired private WorkTaskRepository taskRepo;
    @Autowired private ExecutionRunRepository runRepo;
    @Autowired private ContextSnapshotRepository snapshotRepo;
    @Autowired private MemoryFactRepository memoryFactRepo;
    @Autowired private MessageRepository messageRepo;
    @Autowired private TaskAssignmentRepository assignmentRepo;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private WorkspaceService workspaceService;
    @Autowired private CredentialRedactionService credentialRedaction;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public void ensureNodeRuntime(Node node) {
        if (node.getType() != NodeType.AI) return;
        ensureMemoryFile(node.getId(), MEMORY_FILE, DEFAULT_MEMORY);
        ensureMemoryFile(node.getId(), BRIEF_FILE, DEFAULT_BRIEF);
        ensureMemoryFile(node.getId(), TASKS_FILE, DEFAULT_TASKS);
        ensureMemoryFile(node.getId(), DECISIONS_FILE, DEFAULT_DECISIONS);
    }

    public void refreshNodeMemoryFiles(Node node) {
        ensureNodeRuntime(node);
        if (node.getType() != NodeType.AI) return;
        rebuildBriefFile(node.getId());
        rebuildTaskFile(node.getId());
        rebuildDecisionFile(node.getId());
        compactMemoryFile(node.getId(), MEMORY_FILE);
    }

    public WorkTask getOrCreateTask(String providedTaskId, String originNodeId, String targetNodeId, String content) {
        if (providedTaskId != null && !providedTaskId.isBlank()) {
            Optional<WorkTask> existing = taskRepo.findById(providedTaskId);
            if (existing.isPresent()) {
                WorkTask task = existing.get();
                if (task.getStatus().isTerminal()) {
                    throw new IllegalStateException("任务已结束，不能追加新消息；请创建新任务");
                }
                return task;
            }
        }

        WorkTask task = new WorkTask();
        task.setId(providedTaskId != null && !providedTaskId.isBlank()
            ? providedTaskId
            : UUID.randomUUID().toString());
        String safeContent = credentialRedaction.redact(content);
        task.setTitle(summarize(safeContent, 80));
        task.setSummary(summarize(safeContent, 800));
        task.setContractJson(rootTaskContract(safeContent));
        task.setOriginNodeId(originNodeId);
        task.setCoordinatorNodeId(targetNodeId);
        task.setCurrentNodeId(targetNodeId);
        task.setStatus(TaskStatus.IN_PROGRESS);
        return taskRepo.save(task);
    }

    @org.springframework.transaction.annotation.Transactional
    public WorkTask createAuthorizedTask(String originNodeId, String targetNodeId, String content,
            com.ainodes.modules.scheduling.application.TaskContractPolicy.Options options) {
        WorkTask task = new WorkTask();
        task.setId(UUID.randomUUID().toString());
        task.setOriginNodeId(originNodeId);
        task.setCoordinatorNodeId(targetNodeId);
        task.setCurrentNodeId(targetNodeId);
        task.setTitle(summarize(credentialRedaction.redact(content),80));
        task.setSummary(summarize(credentialRedaction.redact(content),800));
        task.setStatus(TaskStatus.IN_PROGRESS);
        instructions.configure(task,credentialRedaction.redact(content),options,1);
        taskRepo.saveAndFlush(task);
        instructions.recordRevision(task,"初始任务要求");
        return task;
    }

    private String rootTaskContract(String content) {
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("objective", summarize(content, 2000));
        contract.put("inputs", List.of());
        contract.put("constraints", List.of());
        contract.put("deliverables", List.of());
        contract.put("acceptance_criteria", List.of(
            "完成发起消息中明确要求的工作",
            "提供可核对的结果、交付物和验证依据"));
        contract.put("deadline", "");
        contract.put("report_policy", "ON_BLOCKED_OR_COMPLETED");
        try {
            return objectMapper.writeValueAsString(contract);
        } catch (Exception e) {
            throw new IllegalStateException("无法创建根任务契约", e);
        }
    }

    public Optional<WorkTask> findTask(String taskId) {
        if (taskId == null || taskId.isBlank()) return Optional.empty();
        return taskRepo.findById(taskId);
    }

    public Message findTriggerMessage(String nodeId) {
        List<Message> pending = messageRepo
            .findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtDesc(nodeId);
        return pending.stream().filter(this::hasNonTerminalTask).findFirst().orElse(null);
    }

    public Message findTriggerMessage(String nodeId, String triggerMessageId) {
        if (triggerMessageId == null || triggerMessageId.isBlank()) return findTriggerMessage(nodeId);
        return messageRepo.findById(triggerMessageId)
            .filter(message -> nodeId.equals(message.getToNodeId()))
            .filter(message -> !message.isProcessed())
            .filter(Message::isExecutionRequired)
            .filter(this::hasNonTerminalTask)
            .orElse(null);
    }

    private boolean hasNonTerminalTask(Message message) {
        if (message.getTaskId() == null || message.getTaskId().isBlank()) return true;
        return taskRepo.findById(message.getTaskId())
            .map(task -> !task.getStatus().isTerminal() && task.getInstructionRevision()==message.getInstructionRevision())
            .orElse(true);
    }

    public WorkTask resolveTaskForRun(Node node, Message triggerMessage) {
        if (triggerMessage != null && triggerMessage.getTaskId() != null) {
            return taskRepo.findById(triggerMessage.getTaskId())
                .orElseGet(() -> getOrCreateTask(triggerMessage.getTaskId(),
                    triggerMessage.getFromNodeId(), triggerMessage.getToNodeId(), triggerMessage.getContent()));
        }

        if (triggerMessage != null) {
            WorkTask task = getOrCreateTask(null, triggerMessage.getFromNodeId(),
                triggerMessage.getToNodeId(), triggerMessage.getContent());
            triggerMessage.setTaskId(task.getId());
            triggerMessage.setSummary(summarize(triggerMessage.getContent(), 240));
            triggerMessage.setRound((int) messageRepo.countByTaskId(task.getId()) + 1);
            messageRepo.save(triggerMessage);
            return task;
        }

        return null;
    }

    @org.springframework.transaction.annotation.Transactional
    public ExecutionRun startRun(String nodeId, WorkTask task, Message triggerMessage) {
        if(task!=null) {
            WorkTask current=taskRepo.lockById(task.getId()).orElseThrow(com.ainodes.modules.scheduling.application.TaskInstructionService.StaleRevision::new);
            if(current.getStatus().isTerminal() || current.getInstructionRevision()!=task.getInstructionRevision()
                || triggerMessage!=null && triggerMessage.getInstructionRevision()!=current.getInstructionRevision())
                throw new com.ainodes.modules.scheduling.application.TaskInstructionService.StaleRevision();
            if(triggerMessage!=null && triggerMessage.getAssignmentId()!=null)assignmentRepo.findById(triggerMessage.getAssignmentId()).ifPresent(a->{
                if(nodeId.equals(a.getAssigneeNodeId()) && a.getInstructionRevision()==current.getInstructionRevision()
                        && !Set.of(AssignmentStatus.COMPLETED,AssignmentStatus.FAILED,AssignmentStatus.CANCELLED,AssignmentStatus.SUPERSEDED).contains(a.getStatus())) {
                    a.setStatus(AssignmentStatus.RUNNING);assignmentRepo.save(a);
                }
            });
        }
        ExecutionRun run = new ExecutionRun();
        run.setId(UUID.randomUUID().toString());
        run.setNodeId(nodeId);
        run.setTaskId(task != null ? task.getId() : null);
        run.setInstructionRevision(task != null ? task.getInstructionRevision() : 0);
        run.setTriggerMessageId(triggerMessage != null ? triggerMessage.getId() : null);
        run.setConfigVersion(dynamicConfig.current().version());
        run.setRoundNumber(task != null ? task.getRoundCount() + 1 : 0);
        return runRepo.save(run);
    }

    public ContextSnapshot saveContextSnapshot(String nodeId, WorkTask task, ExecutionRun run,
                                               String systemPrompt, List<Map<String, Object>> messages) {
        StringBuilder content = new StringBuilder();
        content.append("# SYSTEM\n\n").append(systemPrompt).append("\n\n# MESSAGES\n\n");
        for (Map<String, Object> message : messages) {
            content.append("## ").append(message.get("role")).append("\n\n");
            Object msgContent = message.get("content");
            content.append(msgContent == null ? "" : String.valueOf(msgContent)).append("\n\n");
        }

        ContextSnapshot snapshot = new ContextSnapshot();
        snapshot.setId(UUID.randomUUID().toString());
        snapshot.setNodeId(nodeId);
        snapshot.setTaskId(task != null ? task.getId() : null);
        snapshot.setRunId(run != null ? run.getId() : null);
        snapshot.setInstructionRevision(run != null ? run.getInstructionRevision() : 0);
        snapshot.setContent(content.toString());
        snapshot.setMessageCount(messages.size());
        snapshot.setEstimatedTokens(content.length() / 4);
        ContextSnapshot saved = snapshotRepo.save(snapshot);
        if (run != null) {
            run.setContextSnapshotId(saved.getId());
            runRepo.save(run);
        }
        return saved;
    }

    public void finishRun(ExecutionRun run, boolean success, String errorMessage) {
        if (run == null) return;
        LocalDateTime finished = LocalDateTime.now();
        // A stopped run is already terminal. A delayed provider response must not overwrite it.
        if (runRepo.finishOpenRun(run.getId(), success ? "SUCCESS" : "FAILED", finished, errorMessage) == 0) return;
        run.setStatus(success ? "SUCCESS" : "FAILED");
        run.setErrorMessage(errorMessage);
        run.setFinishedAt(finished);

        if (run.getTaskId() != null) {
            taskRepo.findById(run.getTaskId()).ifPresent(task -> {
                if(task.getInstructionRevision()!=run.getInstructionRevision()) return;
                task.setRoundCount(Math.max(task.getRoundCount(), run.getRoundNumber()));
                if(task.getStatus().isTerminal()){taskRepo.save(task);return;}
                if (!success) {
                    task.setCurrentNodeId(run.getNodeId());
                } else if (task.getStatus() != TaskStatus.WAITING_HUMAN
                        && task.getStatus() != TaskStatus.WAITING_NODE
                        && task.getStatus() != TaskStatus.REVIEWING
                        && !task.getStatus().isTerminal()) {
                    task.setCurrentNodeId(run.getNodeId());
                    task.setStatus(TaskStatus.IN_PROGRESS);
                }
                taskRepo.save(task);
            });
        }
    }

    public void markProcessed(String nodeId, WorkTask task, Set<String> visibleMessageIds) {
        List<Message> pending = task != null
            ? messageRepo.findByToNodeIdAndTaskIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(
                nodeId, task.getId())
            : messageRepo.findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(nodeId);
        for (Message message : pending) {
            // A node may have multiple assignments in one task. Only acknowledge events
            // included in this execution's context; other branches and new arrivals remain runnable.
            if (visibleMessageIds == null || !visibleMessageIds.contains(message.getId())) continue;
            message.setProcessed(true);
            message.setExecutionRequired(false);
            messageRepo.save(message);
        }
    }

    public void recordOutgoingMessage(Message message) {
        if (message == null || message.getTaskId() == null) return;
        if(message.getIntent()==MessageIntent.TASK_DISCUSSION || message.getIntent()==MessageIntent.TASK_REVISION)return;
        rememberFact(message.getFromNodeId(), message.getTaskId(), message.getId(),
            message.getIntent() == MessageIntent.APPROVAL_SUBMISSION ? "approval" :
                message.getIntent() == MessageIntent.RESULT_SUBMISSION ? "result" :
                message.getIntent() == MessageIntent.BLOCKER ? "blocker" : "handoff",
            message.getSummary() != null ? message.getSummary() : summarize(message.getContent(), 300));
        updateTaskStateFromMessage(message);
        updateTaskFiles(message.getFromNodeId(), message.getTaskId());
        updateTaskFiles(message.getToNodeId(), message.getTaskId());
        rebuildBriefFile(message.getFromNodeId());
        rebuildBriefFile(message.getToNodeId());
    }

    public void afterRun(Node node, WorkTask task, ExecutionRun run) {
        if(task!=null && taskRepo.findById(task.getId()).map(t->t.getInstructionRevision()!=run.getInstructionRevision()).orElse(true))return;
        ensureNodeRuntime(node);
        if (task == null) {
            rebuildTaskFile(node.getId());
            rebuildDecisionFile(node.getId());
            rebuildBriefFile(node.getId());
            compactMemoryFile(node.getId(), MEMORY_FILE);
            return;
        }

        List<Message> nodeTaskMessages = relevantTaskMessages(node.getId(), task.getId());
        List<Message> relevant = nodeTaskMessages.stream()
            .skip(Math.max(0, nodeTaskMessages.size() - 8))
            .toList();

        for (Message message : relevant) {
            String type = message.getType() == MessageType.APPROVAL_RESULT ? "feedback" :
                message.getType() == MessageType.APPROVAL_REQUEST ? "approval" : "message";
            rememberFact(node.getId(), task.getId(), message.getId(), type,
                message.getSummary() != null ? message.getSummary() : summarize(message.getContent(), 300));
        }

        updateTaskFiles(node.getId(), task.getId());
        rebuildDecisionFile(node.getId());
        rebuildBriefFile(node.getId());
        compactMemoryFile(node.getId(), MEMORY_FILE);
    }

    public String buildMemoryContext(Node node, WorkTask task, String assignmentId, String recallQuery) {
        ensureNodeRuntime(node);
        if (task != null) {
            updateTaskFiles(node.getId(), task.getId());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("## 当前授权的任务与记忆\n\n");
        sb.append("以下内容已经按 nodeId、taskId 和 assignmentId 筛选；未出现的信息不可访问。\n\n");

        if (task != null) {
            sb.append("### 当前任务\n");
            sb.append("- taskId: `").append(task.getId()).append("`\n");
            sb.append("- 标题: ").append(task.getTitle()).append("\n");
            sb.append("- 状态: ").append(task.getStatus()).append("\n");
            sb.append("- 摘要: ").append(task.getSummary()).append("\n\n");
        }

        sb.append(buildWorklistContext(node.getId(), task, assignmentId)).append("\n");

        List<MemoryFact> recalled = recall(node.getId(), task != null ? task.getId() : null,
            assignmentId, recallQuery);
        if (!recalled.isEmpty()) {
            sb.append("### 相关长期记忆\n");
            for (MemoryFact fact : recalled) {
                sb.append("- [").append(fact.getFactType()).append("] ").append(fact.getContent()).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public String rememberAgentNote(String nodeId, String taskId, String kind, String content) {
        return rememberAgentNote(nodeId, taskId, null, kind, content);
    }

    public String rememberAgentNote(String nodeId, String taskId, String sourceMessageId, String kind, String content) {
        if (!isAiNode(nodeId)) return "错误：只有 AI 节点可以写入长期记忆";
        if (content == null || content.isBlank()) return "错误：content 不能为空";

        String normalizedKind = normalizeNoteKind(kind);
        String compact = summarize(content, 700);
        if (!isMemorableContent(compact)) {
            return "已忽略：该内容更像临时确认/客套/低信息量状态，不适合写入长期记忆";
        }

        // source_message_id is a scoped message reference, not a synthetic deduplication key.
        rememberFact(nodeId, taskId, sourceMessageId, normalizedKind, compact);
        rebuildDecisionFile(nodeId);
        rebuildBriefFile(nodeId);
        return "长期记忆已记录为 [" + normalizedKind + "]：" + compact;
    }

    private String buildWorklistContext(String nodeId, WorkTask task, String assignmentId) {
        StringBuilder sb = new StringBuilder();
        sb.append("### 工作列表 / 待办状态\n");

        List<Message> pending = (task == null ? Stream.<Message>empty()
            : messageRepo.findByToNodeIdAndTaskIdAndProcessedFalseOrderByCreatedAtAsc(nodeId, task.getId()).stream())
            .filter(message -> assignmentId == null || assignmentId.equals(message.getAssignmentId()))
            .sorted(Comparator.comparing(Message::getCreatedAt,
                Comparator.nullsLast(Comparator.naturalOrder())).reversed())
            .limit(8)
            .toList();
        sb.append("未处理输入（最新优先）：\n");
        if (pending.isEmpty()) {
            sb.append("- 无\n");
        } else {
            for (Message message : pending) {
                sb.append("- 来自 ").append(nodeName(message.getFromNodeId()))
                  .append(" · ").append(formatType(message.getType()))
                  .append(" · task `").append(message.getTaskId() == null ? "无" : shortId(message.getTaskId())).append("`")
                  .append("：").append(summarize(message.getSummary() != null ? message.getSummary() : message.getContent(), 180))
                  .append("\n");
            }
        }

        sb.append("当前任务等待回传：\n");
        List<String> waits = task == null ? List.of() : waitingHandoffs(nodeId, task.getId(), assignmentId);
        if (waits.isEmpty()) {
            sb.append("- 无明确等待项\n");
        } else {
            for (String wait : waits) {
                sb.append("- ").append(wait).append("\n");
            }
        }

        sb.append("执行规则：只要未处理输入或等待回传中存在可推进事项，就必须继续推进；");
        sb.append("收到“完成/已交付/等待/随时继续”类消息时，先判断是否需要验收、整合、回传上游或推进下一步，不能直接当作无事结束。\n");
        return sb.toString();
    }

    private List<String> waitingHandoffs(String nodeId, String taskId, String assignmentId) {
        List<Message> messages = relevantTaskMessages(nodeId, taskId);
        if (assignmentId != null) {
            messages = messages.stream()
                .filter(message -> assignmentId.equals(message.getAssignmentId()))
                .toList();
        }
        List<Message> outgoing = messages.stream()
            .filter(m -> nodeId.equals(m.getFromNodeId()))
            .filter(m -> m.getType() == MessageType.CHAT || m.getType() == MessageType.HELP_REQUEST)
            .filter(m -> nodeRepo.findById(m.getToNodeId())
                .map(n -> n.getType() == NodeType.AI)
                .orElse(false))
            .toList();

        List<String> waits = new ArrayList<>();
        for (Message out : outgoing) {
            boolean replied = messages.stream()
                .anyMatch(m -> out.getToNodeId().equals(m.getFromNodeId())
                    && nodeId.equals(m.getToNodeId())
                    && m.getCreatedAt() != null
                    && out.getCreatedAt() != null
                    && m.getCreatedAt().isAfter(out.getCreatedAt()));
            if (!replied) {
                waits.add("等待 " + nodeName(out.getToNodeId()) + " 回传："
                    + summarize(out.getSummary() != null ? out.getSummary() : out.getContent(), 180));
            }
        }
        return waits.stream()
            .skip(Math.max(0, waits.size() - 8))
            .toList();
    }

    private String nodeName(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return "未知节点";
        return nodeRepo.findById(nodeId).map(Node::getName).orElse(nodeId);
    }

    private String formatType(MessageType type) {
        if (type == null) return "消息";
        return switch (type) {
            case CHAT -> "任务/消息";
            case HELP_REQUEST -> "求助";
            case APPROVAL_REQUEST -> "交付/审批";
            case APPROVAL_RESULT -> "审批反馈";
            case SYSTEM_ERROR -> "系统错误";
        };
    }

    public String summarize(String content, int maxLength) {
        if (content == null || content.isBlank()) return "（空内容）";
        String cleaned = content
            .replaceAll("(?s)```.*?```", "[代码块]")
            .replaceAll("[#>*_`\\[\\]()]","")
            .replaceAll("\\s+", " ")
            .trim();
        if (cleaned.length() <= maxLength) return cleaned;
        return cleaned.substring(0, Math.max(0, maxLength - 3)) + "...";
    }

    private void rememberFact(String nodeId, String taskId, String sourceMessageId, String factType, String content) {
        if (!isAiNode(nodeId)) return;
        if (content == null || content.isBlank()) return;
        if (sourceMessageId != null && !sourceMessageId.isBlank()) {
            Optional<MemoryFact> existing = memoryFactRepo.findByNodeIdAndSourceMessageIdAndFactType(
                nodeId, sourceMessageId, factType);
            if (existing.isPresent()) {
                MemoryFact fact = existing.get();
                String summarized = summarize(content, 700);
                if (!summarized.equals(fact.getContent())) {
                    fact.setContent(summarized);
                    fact.setTaskId(taskId);
                    fact.setWeight(Math.max(fact.getWeight(), weightForType(factType)));
                    memoryFactRepo.save(fact);
                }
                return;
            }
        }
        MemoryFact fact = new MemoryFact();
        fact.setId(UUID.randomUUID().toString());
        fact.setNodeId(nodeId);
        fact.setTaskId(taskId);
        fact.setSourceMessageId(sourceMessageId);
        fact.setFactType(factType);
        fact.setContent(summarize(content, 700));
        fact.setWeight(weightForType(factType));
        memoryFactRepo.save(fact);
        appendMemoryLine(nodeId, MEMORY_FILE, "- [" + factType + "] " + fact.getContent());
    }

    private int weightForType(String type) {
        if ("approval".equals(type) || "decision".equals(type)) return 5;
        if ("constraint".equals(type) || "preference".equals(type)) return 5;
        if ("feedback".equals(type) || "handoff".equals(type) || "plan".equals(type)) return 4;
        return 2;
    }

    private String normalizeNoteKind(String kind) {
        if (kind == null || kind.isBlank()) return "note";
        String normalized = kind.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "decision", "决策" -> "decision";
            case "constraint", "约束" -> "constraint";
            case "preference", "偏好" -> "preference";
            case "plan", "计划" -> "plan";
            case "risk", "风险" -> "risk";
            case "result", "成果" -> "result";
            default -> "note";
        };
    }

    private boolean isMemorableContent(String content) {
        if (content == null) return false;
        String compact = content.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (compact.length() < 12) return false;
        boolean hasStableSignal = containsAny(compact,
            "决策", "约束", "偏好", "计划", "风险", "成果", "产出", "文件", "验收",
            "完成", "交付", "接口", "结论", "通过", "阻塞", "原因", "下一步",
            "decision", "constraint", "preference", "plan", "risk", "result");
        if (hasStableSignal) return true;
        return compact.length() >= 30 && !containsAny(compact,
            "收到", "好的", "谢谢", "辛苦", "随时联系", "随时沟通", "已了解",
            "当前没有", "暂无", "无明确", "等待回复");
    }

    private boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private List<MemoryFact> recall(String nodeId, String taskId, String assignmentId, String query) {
        String q = summarize(query == null ? "" : query, 120);
        List<MemoryFact> facts = new ArrayList<>();
        if (!q.isBlank() && !"（空内容）".equals(q)) {
            facts.addAll(memoryFactRepo.searchRelevantInScope(nodeId, taskId, q));
        }
        if (facts.isEmpty() && taskId != null) {
            facts.addAll(memoryFactRepo.findByNodeIdAndTaskIdOrderByUpdatedAtDesc(nodeId, taskId));
        }
        if (facts.isEmpty()) {
            facts.addAll(memoryFactRepo.findByNodeIdAndTaskIdIsNullOrderByUpdatedAtDesc(nodeId));
        }
        return facts.stream()
            .filter(fact -> visibleInAssignment(fact, assignmentId))
            .filter(distinctByContent())
            .limit(RECALL_LIMIT)
            .toList();
    }

    private List<String> waitingHandoffs(String nodeId, String taskId) {
        return waitingHandoffs(nodeId, taskId, null);
    }

    private boolean visibleInAssignment(MemoryFact fact, String assignmentId) {
        if (assignmentId == null) return true;
        if (fact.getTaskId() == null) return true;
        if (fact.getSourceMessageId() == null || fact.getSourceMessageId().startsWith("agent-note:")) return false;
        return messageRepo.findById(fact.getSourceMessageId())
            .map(message -> assignmentId.equals(message.getAssignmentId()))
            .orElse(false);
    }

    private java.util.function.Predicate<MemoryFact> distinctByContent() {
        Set<String> seen = new HashSet<>();
        return fact -> seen.add(fact.getContent());
    }

    private void updateTaskFiles(String nodeId, String taskId) {
        if (nodeId == null || taskId == null) return;
        if (!isAiNode(nodeId)) return;
        Optional<WorkTask> taskOpt = taskRepo.findById(taskId);
        if (taskOpt.isEmpty()) return;
        WorkTask task = taskOpt.get();
        List<Message> messages = relevantTaskMessages(nodeId, taskId);
        String lines = messages.stream()
            .map(m -> "- R" + m.getRound() + " `" + m.getId().substring(0, Math.min(8, m.getId().length())) + "` "
                + summarize(m.getSummary() != null ? m.getSummary() : m.getContent(), 160))
            .collect(Collectors.joining("\n"));

        String content = """
            # TASKS

            ## 当前任务
            - taskId: `%s`
            - 标题: %s
            - 状态: %s
            - 轮次: %d
            - 摘要: %s

            ## 最近事件
            %s
            """.formatted(task.getId(), task.getTitle(), task.getStatus(), task.getRoundCount(),
                task.getSummary(), lines.isBlank() ? "- 暂无事件" : lines);
        workspaceService.saveArtifact(nodeId, "memory/TASKS.md", content, nodeId);
        rebuildTaskFile(nodeId);
    }

    private void rebuildTaskFile(String nodeId) {
        if (!isAiNode(nodeId)) return;

        LinkedHashSet<String> taskIds = new LinkedHashSet<>();
        runRepo.findByNodeIdOrderByStartedAtDesc(nodeId).stream()
            .map(ExecutionRun::getTaskId)
            .filter(id -> id != null && !id.isBlank())
            .forEach(taskIds::add);
        messageRepo.findByNodeIdOrderByCreatedAt(nodeId).stream()
            .map(Message::getTaskId)
            .filter(id -> id != null && !id.isBlank())
            .forEach(taskIds::add);

        List<WorkTask> tasks = taskIds.stream()
            .map(taskRepo::findById)
            .flatMap(Optional::stream)
            .sorted(Comparator
                .comparing(WorkTask::getUpdatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .reversed())
            .limit(8)
            .toList();

        if (tasks.isEmpty()) {
            workspaceService.saveArtifact(nodeId, TASKS_FILE, DEFAULT_TASKS, nodeId);
            return;
        }

        StringBuilder content = new StringBuilder("# TASKS\n\n");
        List<WorkTask> active = tasks.stream()
            .filter(task -> !task.getStatus().isTerminal())
            .toList();
        content.append("## 活动任务\n");
        if (active.isEmpty()) {
            content.append("- 当前没有活动任务。\n");
        } else {
            for (WorkTask task : active) {
                content.append(taskSummaryBlock(nodeId, task));
            }
        }

        content.append("\n## 最近任务\n");
        for (WorkTask task : tasks) {
            content.append("- `").append(shortId(task.getId())).append("` ")
                .append(task.getStatus()).append(" · ")
                .append(task.getTitle()).append("\n");
        }
        workspaceService.saveArtifact(nodeId, TASKS_FILE, content.toString(), nodeId);
    }

    private String taskSummaryBlock(String nodeId, WorkTask task) {
        List<Message> messages = relevantTaskMessages(nodeId, task.getId());
        List<Message> recent = messages.stream()
            .skip(Math.max(0, messages.size() - 8))
            .toList();
        String events = recent.stream()
            .map(m -> "- R" + m.getRound() + " `" + shortId(m.getId()) + "` "
                + summarize(m.getSummary() != null ? m.getSummary() : m.getContent(), 180))
            .collect(Collectors.joining("\n"));
        return """
            ### %s
            - taskId: `%s`
            - 状态: %s
            - 轮次: %d
            - 摘要: %s
            - 最近事件:
            %s

            """.formatted(task.getTitle(), task.getId(), task.getStatus(), task.getRoundCount(),
                task.getSummary(), events.isBlank() ? "- 暂无事件" : events);
    }

    private void rebuildDecisionFile(String nodeId) {
        if (!isAiNode(nodeId)) return;
        List<MemoryFact> facts = memoryFactRepo.findByNodeIdOrderByUpdatedAtDesc(nodeId).stream()
            .filter(f -> "approval".equals(f.getFactType())
                || "feedback".equals(f.getFactType())
                || "decision".equals(f.getFactType())
                || "constraint".equals(f.getFactType())
                || "preference".equals(f.getFactType()))
            .filter(distinctByContent())
            .limit(30)
            .toList();
        if (facts.isEmpty()) {
            workspaceService.saveArtifact(nodeId, DECISIONS_FILE, DEFAULT_DECISIONS, nodeId);
            return;
        }
        String lines = facts.stream()
            .map(f -> "- [" + f.getFactType() + "] " + f.getContent())
            .collect(Collectors.joining("\n"));
        workspaceService.saveArtifact(nodeId, DECISIONS_FILE, "# DECISIONS\n\n" + lines + "\n", nodeId);
    }

    private void rebuildBriefFile(String nodeId) {
        if (!isAiNode(nodeId)) return;

        List<WorkTask> activeTasks = taskRepo.findAll().stream()
            .filter(task -> nodeId.equals(task.getCurrentNodeId())
                || relevantTaskMessages(nodeId, task.getId()).stream()
                    .anyMatch(m -> nodeId.equals(m.getFromNodeId()) || nodeId.equals(m.getToNodeId())))
            .filter(task -> !task.getStatus().isTerminal())
            .sorted(Comparator
                .comparing(WorkTask::getUpdatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .reversed())
            .limit(5)
            .toList();

        List<MemoryFact> stableFacts = memoryFactRepo.findByNodeIdOrderByUpdatedAtDesc(nodeId).stream()
            .filter(f -> "decision".equals(f.getFactType())
                || "constraint".equals(f.getFactType())
                || "preference".equals(f.getFactType())
                || "plan".equals(f.getFactType())
                || "result".equals(f.getFactType()))
            .filter(distinctByContent())
            .limit(8)
            .toList();

        List<String> waits = activeTasks.stream()
            .flatMap(task -> waitingHandoffs(nodeId, task.getId()).stream())
            .limit(8)
            .toList();

        StringBuilder content = new StringBuilder("# BRIEF\n\n");
        content.append("## 当前定位\n");
        if (stableFacts.isEmpty()) {
            content.append("- 暂无稳定项目/协作摘要。\n");
        } else {
            for (MemoryFact fact : stableFacts) {
                content.append("- [").append(fact.getFactType()).append("] ")
                    .append(fact.getContent()).append("\n");
            }
        }

        content.append("\n## 正在推进\n");
        if (activeTasks.isEmpty()) {
            content.append("- 暂无活动任务。\n");
        } else {
            for (WorkTask task : activeTasks) {
                content.append("- `").append(shortId(task.getId())).append("` ")
                    .append(task.getStatus()).append(" · ")
                    .append(summarize(task.getTitle(), 120)).append("：")
                    .append(summarize(task.getSummary(), 180)).append("\n");
            }
        }

        content.append("\n## 等待回传\n");
        if (waits.isEmpty()) {
            content.append("- 无明确等待项。\n");
        } else {
            for (String wait : waits) {
                content.append("- ").append(wait).append("\n");
            }
        }

        content.append("\n## 协作注意\n");
        content.append("- AI-AI 消息只传任务、状态、产出、验收结论、阻塞和明确问题；不传客套确认。\n");
        content.append("- 给下游节点派任务时写清输入、约束、产出文件、验收标准和是否需要继续分派。\n");
        workspaceService.saveArtifact(nodeId, BRIEF_FILE, content.toString(), nodeId);
    }

    private List<Message> relevantTaskMessages(String nodeId, String taskId) {
        if (nodeId == null || taskId == null) return List.of();
        return messageRepo.findByTaskIdOrderByCreatedAtAsc(taskId).stream()
            .filter(m -> nodeId.equals(m.getFromNodeId()) || nodeId.equals(m.getToNodeId()))
            .toList();
    }

    private void updateTaskStateFromMessage(Message message) {
        taskRepo.findById(message.getTaskId()).ifPresent(task -> {
            if (task.getStatus().isTerminal() || task.getInstructionRevision()!=message.getInstructionRevision()) {
                return;
            }
            NodeType targetType = nodeRepo.findById(message.getToNodeId())
                .map(Node::getType)
                .orElse(NodeType.AI);
            MessageIntent intent = message.getIntent() == null ? MessageIntent.LEGACY_CHAT : message.getIntent();
            boolean updateCurrentNode = true;
            if (intent == MessageIntent.APPROVAL_RESULT
                    && "APPROVED".equals(structuredDecision(message))) {
                if (message.getAssignmentId() != null) {
                    assignmentRepo.findById(message.getAssignmentId()).ifPresent(assignment -> {
                        assignment.setStatus(AssignmentStatus.COMPLETED);
                        assignment.setCompletedAt(LocalDateTime.now());
                        assignmentRepo.save(assignment);
                    });
                    task.setStatus(TaskStatus.IN_PROGRESS);
                    task.setCompletedAt(null);
                    updateCurrentNode = false;
                } else {
                    // Root approval resumes the coordinator so it can report the approved
                    // outcome and close the task explicitly through task_complete.
                    task.setStatus(TaskStatus.IN_PROGRESS);
                    task.setCompletedAt(null);
                }
            } else if (intent == MessageIntent.APPROVAL_RESULT) {
                if (message.getAssignmentId() != null) {
                    assignmentRepo.findById(message.getAssignmentId()).ifPresent(assignment -> {
                        assignment.setStatus(AssignmentStatus.REWORK);
                        assignmentRepo.save(assignment);
                    });
                    task.setStatus(TaskStatus.WAITING_NODE);
                } else {
                    task.setStatus(TaskStatus.IN_PROGRESS);
                }
                task.setCompletedAt(null);
            } else if (intent == MessageIntent.APPROVAL_SUBMISSION) {
                task.setStatus(TaskStatus.REVIEWING);
                task.setCompletedAt(null);
            } else if (intent == MessageIntent.PERMISSION_REQUEST
                    || intent == MessageIntent.HUMAN_INPUT_REQUEST
                    || intent == MessageIntent.HUMAN_ACTION_REQUEST) {
                task.setStatus(TaskStatus.WAITING_HUMAN);
            } else if (intent == MessageIntent.PERMISSION_RESULT
                    || intent == MessageIntent.HUMAN_INPUT_RESPONSE
                    || intent == MessageIntent.HUMAN_ACTION_RESULT) {
                task.setStatus(TaskStatus.IN_PROGRESS);
            } else if (intent == MessageIntent.TASK_ASSIGNMENT
                    || intent == MessageIntent.QUESTION
                    || intent == MessageIntent.QUESTION_ANSWER
                    || intent == MessageIntent.RESULT_SUBMISSION
                    || intent == MessageIntent.BLOCKER) {
                task.setStatus(TaskStatus.WAITING_NODE);
            } else if (intent == MessageIntent.RESULT_REVIEW) {
                String decision = structuredDecision(message);
                if ("ACCEPT".equals(decision)) {
                    // Acceptance is an internal state transition; it does not wake the
                    // assignee and must not make the parent look like it is waiting on it.
                    task.setStatus(TaskStatus.IN_PROGRESS);
                    updateCurrentNode = false;
                } else {
                    task.setStatus(TaskStatus.WAITING_NODE);
                }
            } else if (intent == MessageIntent.PROGRESS_UPDATE || intent == MessageIntent.HUMAN_REPORT) {
                // Informational events do not move the active node. A report that explicitly
                // asks for a decision does put the task into the human-waiting state.
                updateCurrentNode = false;
                if (message.isRequiresResponse() && intent == MessageIntent.HUMAN_REPORT) {
                    task.setStatus(TaskStatus.WAITING_HUMAN);
                }
            } else {
                task.setStatus(targetType == NodeType.HUMAN ? TaskStatus.WAITING_HUMAN
                    : targetType == NodeType.AI ? TaskStatus.WAITING_NODE : TaskStatus.IN_PROGRESS);
            }
            if (updateCurrentNode) task.setCurrentNodeId(message.getToNodeId());
            taskRepo.save(task);
        });
    }

    private String structuredDecision(Message message) {
        if (message == null || message.getStructuredPayload() == null) return "";
        try {
            var decision = objectMapper.readTree(message.getStructuredPayload()).get("decision");
            return decision == null ? "" : decision.asText("").trim().toUpperCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    public void appendRunThinking(ExecutionRun run, String fragment) {
        if (run == null || fragment == null || fragment.isBlank()) return;
        String existing = run.getThinkingContent();
        String combined = existing == null || existing.isBlank()
            ? fragment.trim()
            : existing.trim() + "\n\n---\n\n" + fragment.trim();
        if (combined.length() > 200_000) {
            combined = combined.substring(combined.length() - 200_000);
        }
        run.setThinkingContent(combined);
        run.setThinkingUpdatedAt(LocalDateTime.now());
        runRepo.save(run);
    }

    private void ensureMemoryFile(String nodeId, String fileName, String defaultContent) {
        try {
            String content = workspaceService.readArtifact(nodeId, fileName);
            if (content == null || content.isBlank()) {
                workspaceService.saveArtifact(nodeId, fileName, defaultContent, nodeId);
            }
        } catch (Exception e) {
            workspaceService.saveArtifact(nodeId, fileName, defaultContent, nodeId);
        }
    }

    private String readMemoryFile(String nodeId, String fileName) {
        try {
            return workspaceService.readArtifact(nodeId, fileName);
        } catch (Exception e) {
            return "（记忆文件暂不可读：" + e.getMessage() + "）";
        }
    }

    private void appendMemoryLine(String nodeId, String fileName, String line) {
        if (!isAiNode(nodeId)) return;
        String existing = readMemoryFile(nodeId, fileName);
        if (existing.contains(line)) return;
        workspaceService.saveArtifact(nodeId, fileName, existing.trim() + "\n" + line + "\n", nodeId);
        compactMemoryFile(nodeId, fileName);
    }

    private void compactMemoryFile(String nodeId, String fileName) {
        String existing = readMemoryFile(nodeId, fileName);
        List<String> lines = Arrays.stream(existing.split("\\R"))
            .filter(line -> !line.isBlank())
            .toList();
        if (lines.size() <= MEMORY_LINE_LIMIT) return;
        List<String> compacted = new ArrayList<>();
        compacted.add("# MEMORY");
        compacted.add("");
        compacted.add("- 较早记忆已压缩。以下保留最近和最重要的记忆条目。");
        compacted.addAll(lines.subList(Math.max(0, lines.size() - (MEMORY_LINE_LIMIT - 3)), lines.size()));
        workspaceService.saveArtifact(nodeId, fileName, String.join("\n", compacted) + "\n", nodeId);
    }

    private String shortId(String id) {
        if (id == null || id.isBlank()) return "no-id";
        return id.substring(0, Math.min(8, id.length()));
    }

    public String formatMessageMetadata(Message msg) {
        if (msg == null) return "";
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("taskId", msg.getTaskId());
        meta.put("round", msg.getRound());
        meta.put("summary", msg.getSummary());
        meta.put("parentMessageId", msg.getParentMessageId());
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            return meta.toString();
        }
    }

    private boolean isAiNode(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return false;
        return nodeRepo.findById(nodeId)
            .map(node -> node.getType() == NodeType.AI)
            .orElse(false);
    }
}
