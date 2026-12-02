package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.integration.xiaohongshu.domain.XiaohongshuReplyDraft;
import com.ainodes.modules.integration.xiaohongshu.infrastructure.persistence.XiaohongshuReplyDraftRepository;
import com.ainodes.modules.publication.domain.PublicationStatus;
import com.ainodes.modules.topology.application.ConnectionCapabilityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.domain.MessageType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class XiaohongshuReplyService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.identity.application.AuditService audit;
    private final XiaohongshuReplyDraftRepository repo;
    private final XiaohongshuService xiaohongshu;
    private final ConnectionCapabilityService capabilities;
    private final MessageService messageService;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    public XiaohongshuReplyService(XiaohongshuReplyDraftRepository repo, XiaohongshuService xiaohongshu,
                                   ConnectionCapabilityService capabilities, MessageService messageService, com.fasterxml.jackson.databind.ObjectMapper mapper) {
        this.repo = repo; this.xiaohongshu = xiaohongshu; this.capabilities = capabilities; this.messageService = messageService; this.mapper = mapper;
    }
    @Transactional
    public XiaohongshuReplyDraft submit(String requesterNodeId, String integrationNodeId, String taskId,
                                        String commentId, String commentPreview, String content) {
        if (!capabilities.canUse(capabilities.resolve(requesterNodeId), integrationNodeId,
                ConnectionCapabilityService.Capability.XIAOHONGSHU_STAGE)) throw new RuntimeException("当前 AI 与小红书节点之间没有有效的直接连线");
        if (commentId == null || commentId.isBlank()) throw new RuntimeException("comment_id 不能为空");
        if (content == null || content.isBlank()) throw new RuntimeException("回复内容不能为空");
        XiaohongshuReplyDraft draft = new XiaohongshuReplyDraft();
        draft.setId(UUID.randomUUID().toString()); draft.setRequesterNodeId(requesterNodeId);
        draft.setIntegrationNodeId(integrationNodeId); draft.setTaskId(taskId); draft.setCommentId(commentId);
        draft.setCommentPreview(trim(commentPreview, 1000)); draft.setContent(trim(content.trim(), 2000));
        var connection = xiaohongshu.requirePublishIdentity(integrationNodeId);
        draft.setTargetConnectionId(connection.getId()); draft.setTargetAccountId(connection.getExternalAccountId());
        draft.setTargetAccountGeneration(connection.getAccountGeneration());
        draft.setStatus(PublicationStatus.PENDING_REVIEW); history(draft, "SUBMITTED", null, "首次提交"); return repo.save(draft);
    }
    public List<XiaohongshuReplyDraft> list(String nodeId) { xiaohongshu.assertXiaohongshuNode(nodeId); return repo.findByIntegrationNodeIdOrderByCreatedAtDesc(nodeId, org.springframework.data.domain.PageRequest.of(0,50)); }
    @Transactional public XiaohongshuReplyDraft reject(String id, String accountId, String reason) {
        XiaohongshuReplyDraft d = required(id); if (d.getStatus() != PublicationStatus.PENDING_REVIEW) throw new RuntimeException("只有待审核回复可以驳回");
        xiaohongshu.assertPublisher(d.getIntegrationNodeId(), accountId);
        if (reason == null || reason.isBlank()) throw new RuntimeException("驳回原因不能为空");
        d.setStatus(PublicationStatus.CHANGES_REQUESTED); d.setReviewerAccountId(accountId); d.setReviewedAt(LocalDateTime.now()); d.setRejectionReason(trim(reason, 2000)); history(d, "REJECTED", accountId, reason); repo.save(d); notifyRequester(d, "小红书评论回复被驳回：" + d.getRejectionReason(), false); return d;
    }
    public XiaohongshuReplyDraft approve(String id, String accountId) {
        XiaohongshuReplyDraft visible = required(id);
        return xiaohongshu.withConnectionLock(visible.getIntegrationNodeId(), () -> {
            XiaohongshuReplyDraft d = required(id);
            if (d.getStatus() != PublicationStatus.PENDING_REVIEW) throw new IllegalStateException("只有待审核回复可以批准");
            xiaohongshu.assertPublisher(d.getIntegrationNodeId(), accountId);
            xiaohongshu.verifyTarget(d.getIntegrationNodeId(), d.getTargetConnectionId(), d.getTargetAccountGeneration(), d.getTargetAccountId());
            d.setReviewerAccountId(accountId); d.setReviewedAt(LocalDateTime.now()); d.setStatus(PublicationStatus.PUBLISHING);
            history(d, "APPROVED", accountId, "已确认目标账号"); repo.saveAndFlush(d);
            try {
                JsonNode result = xiaohongshu.callReply(d.getIntegrationNodeId(), d.getCommentId(), d.getContent());
                if (result.has("success") && !result.path("success").asBoolean(false))
                    throw new com.ainodes.modules.integration.xiaohongshu.infrastructure.XiaohongshuMcpClient.XiaohongshuMcpException("服务明确返回回复失败", false);
                if (!result.path("success").asBoolean(false) && !result.path("text").asText("").trim().matches("^(回复成功|发送成功|评论回复成功)[！!。.]?$"))
                    throw new com.ainodes.modules.integration.xiaohongshu.infrastructure.XiaohongshuMcpClient.XiaohongshuMcpException("服务未返回确定的回复结果", true);
                d.setStatus(PublicationStatus.PUBLISHED);
            } catch (com.ainodes.modules.integration.xiaohongshu.infrastructure.XiaohongshuMcpClient.XiaohongshuMcpException e) {
                d.setStatus(e.isAmbiguous() ? PublicationStatus.NEEDS_RECONCILIATION : PublicationStatus.FAILED); d.setLastError(e.getMessage());
            } catch (Exception e) { d.setStatus(PublicationStatus.NEEDS_RECONCILIATION); d.setLastError(e.getMessage()); }
            history(d, d.getStatus().name(), accountId, d.getLastError()); repo.saveAndFlush(d);
            notifyRequester(d, d.getStatus() == PublicationStatus.PUBLISHED ? "小红书评论回复已发送" : "小红书回复处理状态：" + d.getStatus() + "，" + d.getLastError(), d.getStatus() == PublicationStatus.PUBLISHED);
            return d;
        });
    }

    @Transactional public XiaohongshuReplyDraft revise(String id, String accountId, Map<String, Object> body) {
        XiaohongshuReplyDraft d = required(id); xiaohongshu.assertDraftEditor(d.getIntegrationNodeId(), accountId);
        if (!Set.of(PublicationStatus.CHANGES_REQUESTED, PublicationStatus.FAILED, PublicationStatus.PENDING_REVIEW).contains(d.getStatus()))
            throw new IllegalStateException("当前回复不能修改，结果未知时须先核对");
        if (!(body.get("version") instanceof Number version) || version.longValue() != d.getVersion()) throw new IllegalStateException("回复已更新，请刷新后重试");
        if (!Boolean.TRUE.equals(body.get("confirmAccount"))) throw new IllegalArgumentException("请确认当前目标账号");
        String content = Objects.toString(body.get("content"), "").trim();
        if (content.isBlank() || content.length() > 2000) throw new IllegalArgumentException("回复内容须为 1–2000 字符");
        var connection = xiaohongshu.requirePublishIdentity(d.getIntegrationNodeId());
        history(d, "REVISION_SNAPSHOT", accountId, "保留上一版本"); d.setContent(content); d.setRevision(d.getRevision() + 1);
        d.setTargetConnectionId(connection.getId()); d.setTargetAccountId(connection.getExternalAccountId()); d.setTargetAccountGeneration(connection.getAccountGeneration());
        d.setStatus(PublicationStatus.PENDING_REVIEW); d.setReviewerAccountId(null); d.setReviewedAt(null); d.setRejectionReason(null); d.setLastError(null);
        history(d, "RESUBMITTED", accountId, "重新确认目标账号"); return repo.saveAndFlush(d);
    }

    @Transactional public XiaohongshuReplyDraft reconcile(String id, String accountId, boolean sent, String reason) {
        XiaohongshuReplyDraft d = required(id); xiaohongshu.assertPublisher(d.getIntegrationNodeId(), accountId);
        if (d.getStatus() != PublicationStatus.NEEDS_RECONCILIATION) throw new IllegalStateException("仅结果未知回复需要核对");
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("请提供核对依据");
        d.setStatus(sent ? PublicationStatus.PUBLISHED : PublicationStatus.FAILED);
        d.setLastError(sent ? null : "人工确认未发送：" + reason); history(d, "RECONCILED", accountId, reason); return repo.saveAndFlush(d);
    }

    public void recoverInterruptedReplies() {
        for (XiaohongshuReplyDraft candidate : repo.findAllByStatus(PublicationStatus.PUBLISHING)) {
            xiaohongshu.withConnectionLock(candidate.getIntegrationNodeId(), () -> {
                XiaohongshuReplyDraft draft = required(candidate.getId());
                if (draft.getStatus() == PublicationStatus.PUBLISHING) {
                    draft.setStatus(PublicationStatus.NEEDS_RECONCILIATION); draft.setLastError("发送期间服务中断，请人工核对回复是否已发送");
                    history(draft, "INTERRUPTED", null, draft.getLastError()); repo.saveAndFlush(draft);
                }
                return null;
            });
        }
    }

    private void history(XiaohongshuReplyDraft draft, String action, String accountId, String reason) {
        audit.recordOrganization(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), accountId, "REPLY_" + action, "reply", draft.getId(), Map.of("revision", draft.getRevision(), "status", draft.getStatus().name()));
        try {
            var history = (com.fasterxml.jackson.databind.node.ArrayNode) mapper.readTree(Objects.toString(draft.getHistoryJson(), "[]"));
            Map<String, Object> event = new LinkedHashMap<>(); event.put("action", action); event.put("revision", draft.getRevision());
            event.put("actorAccountId", accountId); event.put("reason", reason); event.put("at", LocalDateTime.now().toString());
            event.put("content", draft.getContent()); event.put("targetAccountId", draft.getTargetAccountId());
            history.add(mapper.valueToTree(event)); draft.setHistoryJson(mapper.writeValueAsString(history));
        } catch (Exception e) { throw new IllegalStateException("无法保存审核记录", e); }
    }
    private XiaohongshuReplyDraft required(String id) { return repo.findById(id).orElseThrow(() -> new RuntimeException("待回复内容不存在")); }
    private String trim(String v, int max) { if (v == null) return ""; return v.length() <= max ? v : v.substring(0, max); }
    private void notifyRequester(XiaohongshuReplyDraft d, String content, boolean approved) {
        if (d.getTaskId() == null || d.getTaskId().isBlank()) return;
        messageService.createStructuredMessage(d.getIntegrationNodeId(), d.getRequesterNodeId(), content,
            MessageType.APPROVAL_RESULT, List.of(), d.getTaskId(), null, content,
            MessageIntent.APPROVAL_RESULT, null, true,
            "{\"replyDraftId\":\"" + d.getId() + "\",\"approved\":" + approved + "}", true);
    }
}
