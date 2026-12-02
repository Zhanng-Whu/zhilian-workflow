package com.ainodes.modules.collaboration.application;

import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.domain.MessageType;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.platform.realtime.WebSocketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class MessageService {

    @Autowired
    private MessageRepository messageRepo;

    @Autowired
    private WebSocketService wsService;

    @Autowired
    private List<MessageCreatedHandler> createdHandlers;

    @Autowired private com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository tasks;
    @Autowired private com.ainodes.modules.scheduling.application.TaskInstructionService instructions;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public Message createMessage(String fromNodeId, String toNodeId, String content,
                                  MessageType type, List<String> attachFiles) {
        return createMessage(fromNodeId, toNodeId, content, type, attachFiles, null, null, null);
    }

    @Transactional
    public Message createMessage(String fromNodeId, String toNodeId, String content,
                                  MessageType type, List<String> attachFiles,
                                  String taskId, String parentMessageId, String summary) {
        return createMessage(fromNodeId, toNodeId, content, type, attachFiles,
            taskId, parentMessageId, summary, true);
    }

    @Transactional
    public Message createMessage(String fromNodeId, String toNodeId, String content,
                                  MessageType type, List<String> attachFiles,
                                  String taskId, String parentMessageId, String summary,
                                  boolean enqueueTarget) {
        return createStructuredMessage(fromNodeId, toNodeId, content, type, attachFiles,
            taskId, parentMessageId, summary, MessageIntent.LEGACY_CHAT,
            null, false, null, enqueueTarget);
    }

    @Transactional
    public Message createStructuredMessage(String fromNodeId, String toNodeId, String content,
                                            MessageType type, List<String> attachFiles,
                                            String taskId, String parentMessageId, String summary,
                                            MessageIntent intent, String assignmentId,
                                            boolean requiresResponse, String structuredPayload,
                                            boolean enqueueTarget) {
        Message msg = new Message();
        msg.setId(UUID.randomUUID().toString());
        msg.setFromNodeId(fromNodeId);
        msg.setToNodeId(toNodeId);
        msg.setContent(content);
        msg.setType(type);
        msg.setIntent(intent == null ? MessageIntent.LEGACY_CHAT : intent);
        msg.setAssignmentId(assignmentId);
        msg.setRequiresResponse(requiresResponse);
        msg.setExecutionRequired(enqueueTarget);
        msg.setStructuredPayload(structuredPayload);
        msg.setTaskId(taskId);
        msg.setParentMessageId(parentMessageId);
        msg.setSummary(summary != null && !summary.isBlank()
                ? summary
                : summarize(content, 240));
        if (taskId != null && !taskId.isBlank()) {
            msg.setRound((int) messageRepo.countByTaskId(taskId) + 1);
        }
        if (attachFiles != null && !attachFiles.isEmpty()) {
            try {
                msg.setAttachments(objectMapper.writeValueAsString(attachFiles));
            } catch (Exception e) {
                msg.setAttachments("[]");
            }
        }
        msg.setProcessed(false);
        if(taskId!=null && tasks!=null) tasks.findById(taskId).ifPresent(task -> {
            msg.setInstructionRevision(task.getInstructionRevision());
            if(task.getInstructionRevision()>0 && attachFiles!=null && !attachFiles.isEmpty()
                    && (msg.getType()==MessageType.APPROVAL_REQUEST || msg.getIntent()==MessageIntent.HUMAN_REPORT || msg.getIntent()==MessageIntent.RESULT_SUBMISSION))
                instructions.bindArtifacts(msg,attachFiles);
        });
        Message saved = messageRepo.save(msg);
        createdHandlers.forEach(handler -> handler.afterMessageCreated(saved, enqueueTarget));
        wsService.pushNewMessage(toNodeId, saved);
        return saved;
    }

    @Transactional
    public Message createMessageWithThinking(String fromNodeId, String toNodeId, String content,
                                              MessageType type, List<String> attachFiles,
                                              String thinkingContent) {
        return createMessageWithThinking(fromNodeId, toNodeId, content, type, attachFiles,
                thinkingContent, null, null, null);
    }

    @Transactional
    public Message createMessageWithThinking(String fromNodeId, String toNodeId, String content,
                                              MessageType type, List<String> attachFiles,
                                              String thinkingContent, String taskId,
                                              String parentMessageId, String summary) {
        Message msg = new Message();
        msg.setId(UUID.randomUUID().toString());
        msg.setFromNodeId(fromNodeId);
        msg.setToNodeId(toNodeId);
        msg.setContent(content);
        msg.setType(type);
        msg.setThinkingContent(thinkingContent);
        msg.setTaskId(taskId);
        msg.setParentMessageId(parentMessageId);
        msg.setSummary(summary != null && !summary.isBlank()
                ? summary
                : summarize(content, 240));
        if (taskId != null && !taskId.isBlank()) {
            msg.setRound((int) messageRepo.countByTaskId(taskId) + 1);
        }
        if (attachFiles != null && !attachFiles.isEmpty()) {
            try {
                msg.setAttachments(objectMapper.writeValueAsString(attachFiles));
            } catch (Exception e) {
                msg.setAttachments("[]");
            }
        }
        msg.setProcessed(false);
        msg.setExecutionRequired(true);
        if(taskId!=null && tasks!=null) tasks.findById(taskId).ifPresent(task -> {
            msg.setInstructionRevision(task.getInstructionRevision());
            if(task.getInstructionRevision()>0 && attachFiles!=null && !attachFiles.isEmpty()
                    && (msg.getType()==MessageType.APPROVAL_REQUEST || msg.getIntent()==MessageIntent.HUMAN_REPORT || msg.getIntent()==MessageIntent.RESULT_SUBMISSION))
                instructions.bindArtifacts(msg,attachFiles);
        });
        Message saved = messageRepo.save(msg);
        createdHandlers.forEach(handler -> handler.afterMessageCreated(saved, true));
        wsService.pushNewMessage(toNodeId, saved);
        return saved;
    }

    private String summarize(String content, int maxLength) {
        if (content == null || content.isBlank()) return "（空内容）";
        String cleaned = content
            .replaceAll("(?s)```.*?```", "[代码块]")
            .replaceAll("[#>*_`\\[\\]()]", "")
            .replaceAll("\\s+", " ")
            .trim();
        if (cleaned.length() <= maxLength) return cleaned;
        return cleaned.substring(0, Math.max(0, maxLength - 3)) + "...";
    }

    public List<Message> getNodeMessages(String nodeId) {
        return messageRepo.findByNodeIdOrderByCreatedAt(nodeId);
    }

    public List<Message> getEdgeMessages(String nodeA, String nodeB) {
        return messageRepo.findBetweenNodes(nodeA, nodeB);
    }

    public List<Message> getTaskMessages(String taskId) {
        if (taskId == null || taskId.isBlank()) return List.of();
        return messageRepo.findByTaskIdOrderByCreatedAtAsc(taskId);
    }

    public List<String> parseAttachments(String attachmentsJson) {
        if (attachmentsJson == null || attachmentsJson.isBlank()) return List.of();
        try {
            return objectMapper.readValue(attachmentsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            return List.of();
        }
    }
}
