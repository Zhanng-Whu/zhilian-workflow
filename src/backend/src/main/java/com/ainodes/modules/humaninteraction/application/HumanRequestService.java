package com.ainodes.modules.humaninteraction.application;

import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.domain.MessageType;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.humaninteraction.domain.HumanRequest;
import com.ainodes.modules.humaninteraction.domain.HumanRequestStatus;
import com.ainodes.modules.humaninteraction.domain.HumanRequestType;
import com.ainodes.modules.humaninteraction.infrastructure.persistence.HumanRequestRepository;
import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.scheduling.domain.AssignmentStatus;
import com.ainodes.modules.scheduling.domain.TaskAssignment;
import com.ainodes.modules.scheduling.domain.TaskStatus;
import com.ainodes.modules.scheduling.domain.WorkTask;
import com.ainodes.modules.scheduling.infrastructure.persistence.TaskAssignmentRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.platform.security.CredentialRedactionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class HumanRequestService {
    private static final Set<HumanRequestStatus> OPEN_STATUSES = EnumSet.of(
        HumanRequestStatus.OPEN, HumanRequestStatus.PARTIAL);

    private final HumanRequestRepository requests;
    private final WorkTaskRepository tasks;
    private final TaskAssignmentRepository assignments;
    private final NodeRepository nodes;
    private final MessageRepository messages;
    private final MessageService messageService;
    private final CredentialRedactionService credentialRedaction;
    private final ObjectMapper objectMapper;

    public HumanRequestService(HumanRequestRepository requests,
                               WorkTaskRepository tasks,
                               TaskAssignmentRepository assignments,
                               NodeRepository nodes,
                               MessageRepository messages,
                               MessageService messageService,
                               CredentialRedactionService credentialRedaction,
                               ObjectMapper objectMapper) {
        this.requests = requests;
        this.tasks = tasks;
        this.assignments = assignments;
        this.nodes = nodes;
        this.messages = messages;
        this.messageService = messageService;
        this.credentialRedaction = credentialRedaction;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public HumanRequest create(HumanRequestType type,
                               String requesterNodeId,
                               String targetHumanNodeId,
                               String taskId,
                               String assignmentId,
                               String parentMessageId,
                               String title,
                               String description,
                               List<String> requiredInputs,
                               String resumeInstruction) {
        WorkTask task = requireActiveTask(taskId);
        Node requester = nodes.findById(requesterNodeId)
            .orElseThrow(() -> new IllegalArgumentException("请求方节点不存在"));
        Node human = nodes.findById(targetHumanNodeId)
            .filter(node -> node.getType() == NodeType.HUMAN)
            .orElseThrow(() -> new IllegalArgumentException("人工请求目标必须是真人节点"));
        String assigneeAccountId = firstNonBlank(human.getOwnerAccountId(), requester.getOwnerAccountId());
        if (assigneeAccountId == null) {
            throw new IllegalArgumentException("目标真人节点和请求方 AI 均未绑定责任人账号");
        }

        HumanRequest request = new HumanRequest();
        request.setId(UUID.randomUUID().toString());
        request.setTaskId(task.getId());
        request.setAssignmentId(blankToNull(assignmentId));
        request.setRequesterNodeId(requesterNodeId);
        request.setTargetHumanNodeId(targetHumanNodeId);
        request.setAssigneeAccountId(assigneeAccountId);
        request.setType(type);
        request.setStatus(HumanRequestStatus.OPEN);
        request.setTitle(limit(title, 300, "需要真人补充输入"));
        request.setDescription(limit(description, 4000, "请补充继续任务所需的信息"));
        request.setResumeInstruction(limit(resumeInstruction, 1000, "收到完整响应后继续当前任务"));
        request.setResponseSchemaJson(writeJson(Map.of(
            "requiredInputs", requiredInputs == null ? List.of() : requiredInputs,
            "requiresFile", type == HumanRequestType.FILE_INPUT,
            "requiresCredentialRef", type == HumanRequestType.CREDENTIAL_SETUP)));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", request.getId());
        payload.put("requestType", type.name());
        payload.put("title", request.getTitle());
        payload.put("description", request.getDescription());
        payload.put("requiredInputs", requiredInputs == null ? List.of() : requiredInputs);
        payload.put("resumeInstruction", request.getResumeInstruction());
        String content = "人工介入请求：" + request.getTitle()
            + "\n\n" + request.getDescription()
            + formatRequired(requiredInputs)
            + "\n\n收到后继续：" + request.getResumeInstruction();
        Message requestMessage = messageService.createStructuredMessage(
            requesterNodeId, targetHumanNodeId, content, MessageType.HELP_REQUEST, List.of(),
            task.getId(), parentMessageId, request.getTitle(), requestIntent(type), assignmentId,
            true, writeJson(payload), false);
        request.setRequestMessageId(requestMessage.getId());
        requests.save(request);

        if (assignmentId != null) {
            assignments.findById(assignmentId).ifPresent(assignment -> {
                if (requesterNodeId.equals(assignment.getAssigneeNodeId())
                        && !isAssignmentTerminal(assignment.getStatus())) {
                    assignment.setStatus(AssignmentStatus.WAITING_HUMAN);
                    assignments.save(assignment);
                }
            });
        }
        task.setStatus(TaskStatus.WAITING_HUMAN);
        task.setCurrentNodeId(requesterNodeId);
        task.setCompletedAt(null);
        tasks.save(task);
        return request;
    }

    public List<HumanRequest> listForHuman(String humanNodeId, Account account) {
        Node human = nodes.findById(humanNodeId)
            .filter(node -> node.getType() == NodeType.HUMAN)
            .orElseThrow(() -> new IllegalArgumentException("真人节点不存在"));
        assertCanAct(human, account);
        return requests.findByTargetHumanNodeIdOrderByCreatedAtDesc(humanNodeId);
    }

    @Transactional
    public HumanRequest respond(String requestId,
                                String humanNodeId,
                                Account account,
                                String content,
                                String credentialRef,
                                List<String> attachFiles) {
        String taskId=requests.findTaskIdByRequestId(requestId).orElseThrow(()->new IllegalArgumentException("人工请求不存在"));
        WorkTask task=tasks.lockById(taskId).orElseThrow(()->new IllegalArgumentException("任务不存在"));
        if(task.getStatus().isTerminal())throw new IllegalStateException("任务已结束");
        HumanRequest request = requests.findById(requestId)
            .orElseThrow(() -> new IllegalArgumentException("人工请求不存在"));
        if (!OPEN_STATUSES.contains(request.getStatus())) {
            throw new IllegalStateException("该人工请求已经关闭，不能重复回复");
        }
        if (!Objects.equals(request.getTargetHumanNodeId(), humanNodeId)) {
            throw new IllegalArgumentException("当前真人节点不是该请求的处理目标");
        }
        Node human = nodes.findById(humanNodeId)
            .orElseThrow(() -> new IllegalArgumentException("真人节点不存在"));
        assertCanAct(human, account);
        Message source=messages.findById(request.getRequestMessageId()).orElseThrow(()->new IllegalStateException("原请求不存在"));
        if(source.getInstructionRevision()!=task.getInstructionRevision())throw new IllegalStateException("任务要求已修订，旧人工请求不能恢复执行");

        String safeContent = content == null ? "" : content.trim();
        String safeCredentialRef = credentialRef == null ? "" : credentialRef.trim();
        List<String> safeFiles = attachFiles == null ? List.of() : attachFiles.stream()
            .filter(Objects::nonNull).map(String::trim).filter(value -> !value.isBlank()).distinct().toList();
        if (credentialRedaction.containsCredential(safeContent)) {
            throw new IllegalArgumentException("回复中不能包含 API Key、Token 或密码；请只填写安全配置引用 credentialRef");
        }
        if (credentialRedaction.containsCredential(safeCredentialRef)) {
            throw new IllegalArgumentException("credentialRef 必须是安全配置名称或引用，不能填写 API Key、Token 或密码明文");
        }
        validateResponse(request.getType(), safeContent, safeCredentialRef, safeFiles);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", request.getId());
        payload.put("requestType", request.getType().name());
        payload.put("content", safeContent);
        payload.put("credentialRef", safeCredentialRef);
        payload.put("artifacts", safeFiles);
        String responseText = "人工请求已响应：" + request.getTitle()
            + (safeContent.isBlank() ? "" : "\n\n补充内容：" + safeContent)
            + (safeCredentialRef.isBlank() ? "" : "\n\n安全配置引用：" + safeCredentialRef)
            + (safeFiles.isEmpty() ? "" : "\n\n已提供文件：\n- " + String.join("\n- ", safeFiles));
        Message response = messageService.createStructuredMessage(
            humanNodeId, request.getRequesterNodeId(), responseText, MessageType.CHAT, safeFiles,
            task.getId(), request.getRequestMessageId(), request.getTitle() + "：人工输入已就绪",
            responseIntent(request.getType()), request.getAssignmentId(), true,
            writeJson(payload), true);

        request.setStatus(HumanRequestStatus.RESPONDED);
        request.setResponseMessageId(response.getId());
        request.setResponseContent(safeContent);
        request.setCredentialRef(blankToNull(safeCredentialRef));
        request.setAttachmentsJson(writeJson(safeFiles));
        request.setRespondedAt(LocalDateTime.now());
        requests.save(request);
        messages.findById(request.getRequestMessageId()).ifPresent(message -> {
            message.setProcessed(true);
            message.setExecutionRequired(false);
            messages.save(message);
        });

        if (request.getAssignmentId() != null) {
            assignments.findById(request.getAssignmentId()).ifPresent(assignment -> {
                if (assignment.getStatus() == AssignmentStatus.WAITING_HUMAN) {
                    assignment.setStatus(AssignmentStatus.RUNNING);
                    assignments.save(assignment);
                }
            });
        }
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setCurrentNodeId(request.getRequesterNodeId());
        task.setCompletedAt(null);
        tasks.save(task);
        return request;
    }

    public HumanRequest validateResponseAttempt(String requestId,
                                                 String humanNodeId,
                                                 Account account,
                                                 String content,
                                                 String credentialRef,
                                                 boolean hasFiles) {
        HumanRequest request = requests.findById(requestId)
            .orElseThrow(() -> new IllegalArgumentException("人工请求不存在"));
        if (!OPEN_STATUSES.contains(request.getStatus())) {
            throw new IllegalStateException("该人工请求已经关闭，不能重复回复");
        }
        if (!Objects.equals(request.getTargetHumanNodeId(), humanNodeId)) {
            throw new IllegalArgumentException("当前真人节点不是该请求的处理目标");
        }
        Node human = nodes.findById(humanNodeId)
            .orElseThrow(() -> new IllegalArgumentException("真人节点不存在"));
        assertCanAct(human, account);
        requireActiveTask(request.getTaskId());

        String safeContent = content == null ? "" : content.trim();
        String safeCredentialRef = credentialRef == null ? "" : credentialRef.trim();
        if (credentialRedaction.containsCredential(safeContent)
                || credentialRedaction.containsCredential(safeCredentialRef)) {
            throw new IllegalArgumentException("响应不能包含 API Key、Token 或密码明文；请使用安全配置引用 credentialRef");
        }
        validateResponse(request.getType(), safeContent, safeCredentialRef,
            hasFiles ? List.of("pending-upload") : List.of());
        return request;
    }

    @Transactional
    public void cancelOpenForTask(String taskId) {
        requests.findByTaskIdAndStatusInOrderByCreatedAtDesc(taskId, OPEN_STATUSES)
            .forEach(request -> {
                request.setStatus(HumanRequestStatus.CANCELLED);
                requests.save(request);
                messages.findById(request.getRequestMessageId()).ifPresent(message -> {
                    message.setProcessed(true);
                    message.setExecutionRequired(false);
                    messages.save(message);
                });
            });
    }

    public boolean hasOpenRequest(String taskId, String requesterNodeId) {
        return requests.existsByTaskIdAndRequesterNodeIdAndStatusIn(taskId, requesterNodeId, OPEN_STATUSES);
    }

    private WorkTask requireActiveTask(String taskId) {
        WorkTask task = tasks.findById(taskId)
            .orElseThrow(() -> new IllegalArgumentException("任务不存在"));
        if (task.getStatus().isTerminal()) {
            throw new IllegalStateException("任务已结束，不能创建或回复人工请求");
        }
        return task;
    }

    private void assertCanAct(Node human, Account account) {
        if (account == null) return;
        boolean admin = "ADMIN".equalsIgnoreCase(account.getRole());
        String boundAccount = human.getOwnerAccountId();
        if (!admin && boundAccount != null && !boundAccount.isBlank()
                && !boundAccount.equals(account.getId())) {
            throw new IllegalArgumentException("当前账号不是该真人节点的绑定操作人");
        }
    }

    private void validateResponse(HumanRequestType type, String content,
                                  String credentialRef, List<String> files) {
        if (type == HumanRequestType.FILE_INPUT && files.isEmpty()) {
            throw new IllegalArgumentException("该请求必须至少上传一个文件");
        }
        if (type == HumanRequestType.CREDENTIAL_SETUP && credentialRef.isBlank()) {
            throw new IllegalArgumentException("该请求必须填写安全配置引用 credentialRef，不能提交明文密钥");
        }
        if (type != HumanRequestType.FILE_INPUT && type != HumanRequestType.CREDENTIAL_SETUP
                && content.isBlank() && files.isEmpty()) {
            throw new IllegalArgumentException("请填写响应内容或上传相关文件");
        }
    }

    private MessageIntent requestIntent(HumanRequestType type) {
        return switch (type) {
            case PERMISSION -> MessageIntent.PERMISSION_REQUEST;
            case HUMAN_ACTION, CREDENTIAL_SETUP -> MessageIntent.HUMAN_ACTION_REQUEST;
            default -> MessageIntent.HUMAN_INPUT_REQUEST;
        };
    }

    private MessageIntent responseIntent(HumanRequestType type) {
        return switch (type) {
            case PERMISSION -> MessageIntent.PERMISSION_RESULT;
            case HUMAN_ACTION, CREDENTIAL_SETUP -> MessageIntent.HUMAN_ACTION_RESULT;
            default -> MessageIntent.HUMAN_INPUT_RESPONSE;
        };
    }

    private boolean isAssignmentTerminal(AssignmentStatus status) {
        return status == AssignmentStatus.COMPLETED || status == AssignmentStatus.FAILED
            || status == AssignmentStatus.CANCELLED;
    }

    private String writeJson(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("人工请求数据序列化失败", e); }
    }

    private String formatRequired(List<String> values) {
        if (values == null || values.isEmpty()) return "";
        return "\n\n需要提供：\n- " + String.join("\n- ", values);
    }

    private String limit(String value, int max, String fallback) {
        String text = value == null ? "" : credentialRedaction.redact(value).trim();
        if (text.isBlank()) text = fallback;
        return text.length() <= max ? text : text.substring(0, max);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) return first;
        if (second != null && !second.isBlank()) return second;
        return null;
    }
}
