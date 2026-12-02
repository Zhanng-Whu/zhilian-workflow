package com.ainodes.modules.publication.application;

import com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuService;
import com.ainodes.modules.integration.xiaohongshu.infrastructure.XiaohongshuMcpClient.XiaohongshuMcpException;
import com.ainodes.modules.publication.domain.*;
import com.ainodes.modules.publication.infrastructure.persistence.*;
import com.ainodes.modules.topology.application.ConnectionCapabilityService;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.domain.MessageType;
import com.ainodes.modules.workspace.application.WorkspaceService;
import com.ainodes.modules.workspace.domain.Artifact;
import com.ainodes.modules.workspace.infrastructure.persistence.ArtifactRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.Instant;
import com.ainodes.modules.integration.domain.IntegrationConnection;
import com.ainodes.platform.tenancy.WorkspaceContext;
import java.util.*;

@Service
public class PublicationService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.identity.application.AuditService audit;
    private final PublicationDraftRepository draftRepo;
    private final PublicationAssetRepository assetRepo;
    private final PublicationAttemptRepository attemptRepo;
    private final ArtifactRepository artifactRepo;
    private final WorkspaceService workspaceService;
    private final XiaohongshuService xiaohongshu;
    private final ConnectionCapabilityService capabilities;
    private final ObjectMapper objectMapper;
    private final MessageService messageService;
    private final com.ainodes.platform.tenancy.WorkspaceQuotaService quota;
    private final com.ainodes.platform.tenancy.WorkspaceFiles workspaceFiles;

    @Value("${xiaohongshu.public-asset-base-url:http://host.docker.internal:8081/api/integrations/xiaohongshu/assets}")
    private String assetBaseUrl;

    public PublicationService(PublicationDraftRepository draftRepo, PublicationAssetRepository assetRepo,
                              PublicationAttemptRepository attemptRepo, ArtifactRepository artifactRepo,
                              WorkspaceService workspaceService, XiaohongshuService xiaohongshu,
                              ConnectionCapabilityService capabilities, ObjectMapper objectMapper,
                              MessageService messageService, com.ainodes.platform.tenancy.WorkspaceQuotaService quota, com.ainodes.platform.tenancy.WorkspaceFiles workspaceFiles) {
        this.draftRepo = draftRepo; this.assetRepo = assetRepo; this.attemptRepo = attemptRepo;
        this.artifactRepo = artifactRepo; this.workspaceService = workspaceService;
        this.xiaohongshu = xiaohongshu; this.capabilities = capabilities; this.objectMapper = objectMapper;
        this.messageService = messageService; this.quota = quota; this.workspaceFiles = workspaceFiles;
    }

    @Transactional
    public PublicationDraft createPending(String requesterNodeId, String integrationNodeId, String taskId,
                                           String title, String content, List<String> imageRefs,
                                           List<String> tags, String visibility, boolean original,
                                           LocalDateTime scheduleAt) {
        xiaohongshu.assertXiaohongshuNode(integrationNodeId);
        if (!capabilities.canUse(capabilities.resolve(requesterNodeId), integrationNodeId,
                ConnectionCapabilityService.Capability.XIAOHONGSHU_STAGE)) {
            throw new RuntimeException("当前 AI 与小红书节点之间没有有效的直接连线");
        }
        String safeTitle = require(title, "标题");
        String safeContent = require(content, "正文");
        if (safeTitle.codePointCount(0, safeTitle.length()) > 20) throw new RuntimeException("小红书标题不能超过 20 个字符");
        if (imageRefs == null || imageRefs.isEmpty()) throw new RuntimeException("图文笔记至少需要一张图片");
        if (imageRefs.size() > 18) throw new RuntimeException("单篇笔记图片数量不能超过 18 张");

        List<Artifact> artifacts = imageRefs.stream().map(ref -> resolveImage(requesterNodeId, ref)).toList();
        String tagsJson = writeJson(tags == null ? List.of() : tags.stream().filter(Objects::nonNull).map(String::trim).filter(v -> !v.isBlank()).limit(10).toList());
        String snapshot = snapshotHash(safeTitle, safeContent, tagsJson, artifacts);

        PublicationDraft draft = new PublicationDraft();
        draft.setId(UUID.randomUUID().toString()); draft.setIntegrationNodeId(integrationNodeId);
        draft.setRequesterNodeId(requesterNodeId); draft.setTaskId(taskId);
        draft.setTitle(safeTitle); draft.setContent(safeContent); draft.setTagsJson(tagsJson);
        draft.setVisibility(normalizeVisibility(visibility)); draft.setOriginalContent(original);
        draft.setScheduleAt(scheduleAt); draft.setStatus(PublicationStatus.PENDING_REVIEW);
        draft.setSnapshotHash(snapshot);
        pinTarget(draft, xiaohongshu.requirePublishIdentity(integrationNodeId));
        validateSchedule(draft);
        draftRepo.save(draft);

        saveAssets(draft, artifacts);
        draft.setSnapshotHash(snapshotHash(draft));
        appendHistory(draft, "SUBMITTED", WorkspaceContext.accountId(), "首次提交");
        draftRepo.saveAndFlush(draft);
        return draft;
    }

    public List<Map<String, Object>> listForNode(String integrationNodeId) {
        xiaohongshu.assertXiaohongshuNode(integrationNodeId);
        return toViews(draftRepo.findByIntegrationNodeIdOrderByCreatedAtDesc(integrationNodeId, org.springframework.data.domain.PageRequest.of(0,50)));
    }

    public Map<String, Object> get(String draftId) {
        return toView(requiredDraft(draftId));
    }

    @Transactional
    public PublicationDraft reject(String draftId, String reviewerAccountId, String reason) {
        PublicationDraft draft = requiredDraft(draftId);
        xiaohongshu.assertPublisher(draft.getIntegrationNodeId(), reviewerAccountId);
        if (draft.getStatus() != PublicationStatus.PENDING_REVIEW) throw new RuntimeException("只有待审核稿可以驳回");
        draft.setStatus(PublicationStatus.CHANGES_REQUESTED);
        draft.setReviewerAccountId(reviewerAccountId); draft.setReviewedAt(LocalDateTime.now());
        draft.setRejectionReason(require(reason, "驳回原因"));
        appendHistory(draft, "REJECTED", reviewerAccountId, draft.getRejectionReason());
        draftRepo.save(draft);
        notifyRequester(draft, "小红书待发布稿已被驳回。修改意见：" + draft.getRejectionReason(), false);
        return draft;
    }

    public Map<String, Object> approveAndPublish(String draftId, String reviewerAccountId) {
        PublicationDraft visible = requiredDraft(draftId);
        return xiaohongshu.withConnectionLock(visible.getIntegrationNodeId(), () -> {
            PublicationDraft draft = requiredDraft(draftId);
            xiaohongshu.assertPublisher(draft.getIntegrationNodeId(), reviewerAccountId);
            if (draft.getStatus() != PublicationStatus.PENDING_REVIEW) throw new IllegalStateException("只有待审核稿可以批准发布");
            xiaohongshu.verifyTarget(draft.getIntegrationNodeId(), draft.getTargetConnectionId(), draft.getTargetAccountGeneration(), draft.getTargetAccountId());
            verifySnapshot(draft); validateSchedule(draft);
            draft.setReviewerAccountId(reviewerAccountId); draft.setReviewedAt(LocalDateTime.now());
            appendHistory(draft, "APPROVED", reviewerAccountId, "已审核当前版本与目标账号");
            if (draft.getScheduleAt() != null) {
                draft.setStatus(PublicationStatus.SCHEDULED); draftRepo.saveAndFlush(draft); return toView(draft);
            }
            draft.setStatus(PublicationStatus.APPROVED); draftRepo.saveAndFlush(draft);
            return executePublish(draft);
        });
    }

    /** Invoked by the scoped scheduler; never delegates an uncancellable remote schedule. */
    public void publishDue() {
        for (PublicationDraft candidate : draftRepo.findAllByStatus(PublicationStatus.SCHEDULED)) {
            if (candidate.getScheduleAt() == null || candidate.getScheduleAt().atZone(ZoneId.of(candidate.getScheduleTimezone())).toInstant().isAfter(Instant.now())) continue;
            xiaohongshu.withConnectionLock(candidate.getIntegrationNodeId(), () -> {
                PublicationDraft draft = requiredDraft(candidate.getId());
                if (draft.getStatus() != PublicationStatus.SCHEDULED) return null;
                try {
                    xiaohongshu.verifyTarget(draft.getIntegrationNodeId(), draft.getTargetConnectionId(), draft.getTargetAccountGeneration(), draft.getTargetAccountId());
                    xiaohongshu.assertPublisher(draft.getIntegrationNodeId(), draft.getReviewerAccountId());
                    verifySnapshot(draft);
                    executePublish(draft);
                } catch (Exception e) {
                    draft.setStatus(draft.getStatus() == PublicationStatus.SCHEDULED ? PublicationStatus.CHANGES_REQUESTED : PublicationStatus.NEEDS_RECONCILIATION); draft.setLastError(e.getMessage());
                    appendHistory(draft, "SCHEDULE_BLOCKED", null, e.getMessage()); draftRepo.saveAndFlush(draft);
                }
                return null;
            });
        }
    }

    public void recoverInterruptedPublications() {
        List<PublicationDraft> candidates = new ArrayList<>(draftRepo.findAllByStatus(PublicationStatus.PUBLISHING));
        candidates.addAll(draftRepo.findAllByStatus(PublicationStatus.APPROVED));
        for (PublicationDraft candidate : candidates) {
            xiaohongshu.withConnectionLock(candidate.getIntegrationNodeId(), () -> {
                PublicationDraft draft = requiredDraft(candidate.getId());
                if (draft.getStatus() != PublicationStatus.PUBLISHING && draft.getStatus() != PublicationStatus.APPROVED) return null;
                draft.setStatus(PublicationStatus.NEEDS_RECONCILIATION);
                draft.setLastError("执行期间服务中断，发布结果需人工核对，系统不会自动重发");
                appendHistory(draft, "INTERRUPTED", null, draft.getLastError()); draftRepo.saveAndFlush(draft); return null;
            });
        }
    }

    private Map<String, Object> executePublish(PublicationDraft draft) {
        draft.setStatus(PublicationStatus.PUBLISHING); draft.setLastError(null); draftRepo.saveAndFlush(draft);

        String idempotencyKey = draft.getId() + ":" + draft.getRevision() + ":" + draft.getSnapshotHash();
        if (attemptRepo.findByIdempotencyKey(idempotencyKey).isPresent()) {
            draft.setStatus(PublicationStatus.NEEDS_RECONCILIATION);
            draft.setLastError("该版本已有发布尝试，系统不会自动重复发布，请人工核对账号主页");
            draftRepo.save(draft); return toView(draft);
        }
        PublicationAttempt attempt = new PublicationAttempt();
        attempt.setId(UUID.randomUUID().toString()); attempt.setDraftId(draft.getId());
        attempt.setIdempotencyKey(idempotencyKey); attempt.setStatus("STARTED"); attemptRepo.saveAndFlush(attempt);

        try {
            List<PublicationAsset> assets = assetRepo.findByDraftIdAndRevisionOrderBySortOrder(draft.getId(), draft.getRevision());
            for (PublicationAsset asset : assets) { asset.setAccessExpiresAt(LocalDateTime.now().plusHours(1)); assetRepo.saveAndFlush(asset); }
            List<String> imageUrls = assets.stream().map(asset -> assetBaseUrl + "/" + WorkspaceContext.requireWorkspaceId() + "/" + asset.getAccessToken()).toList();
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("title", draft.getTitle()); arguments.put("content", draft.getContent());
            arguments.put("images", imageUrls); arguments.put("tags", readTags(draft.getTagsJson()));
            arguments.put("visibility", platformVisibility(draft.getVisibility()));
            arguments.put("is_original", draft.isOriginalContent());
            JsonNode result = xiaohongshu.callPublish(draft.getIntegrationNodeId(), arguments);

            if (result.has("success") && !result.path("success").asBoolean(false))
                throw new XiaohongshuMcpException("服务返回发布失败：" + findText(result, "message", "error"), false);
            String resultNoteId = findText(result, "note_id", "feed_id");
            boolean confirmed = result.path("success").asBoolean(false) || !resultNoteId.isBlank()
                || result.path("text").asText("").trim().matches("^(发布成功|笔记发布成功)[！!。.]?$");
            if (!confirmed) throw new XiaohongshuMcpException("服务未返回可确认的发布结果，请人工核对账号主页", true);
            draft.setStatus(PublicationStatus.PUBLISHED);
            draft.setPublishedAt(LocalDateTime.now());
            draft.setExternalNoteId(resultNoteId);
            draft.setExternalNoteUrl(findText(result, "url", "note_url"));
            attempt.setStatus("SUCCEEDED"); attempt.setResponseSummary(trim(result.toString(), 4000));
        } catch (XiaohongshuMcpException e) {
            draft.setStatus(e.isAmbiguous() ? PublicationStatus.NEEDS_RECONCILIATION : PublicationStatus.FAILED);
            draft.setLastError(e.getMessage()); attempt.setStatus(e.isAmbiguous() ? "UNKNOWN" : "FAILED");
            attempt.setResponseSummary(trim(e.getMessage(), 4000));
        } catch (Exception e) {
            draft.setStatus(PublicationStatus.NEEDS_RECONCILIATION); draft.setLastError(e.getMessage());
            attempt.setStatus("UNKNOWN"); attempt.setResponseSummary(trim(e.getMessage(), 4000));
        }
        appendHistory(draft, draft.getStatus().name(), draft.getReviewerAccountId(), Objects.toString(draft.getLastError(), "发布处理完成"));
        attempt.setFinishedAt(LocalDateTime.now()); attemptRepo.saveAndFlush(attempt); draftRepo.saveAndFlush(draft);
        notifyRequester(draft, draft.getStatus() == PublicationStatus.PUBLISHED || draft.getStatus() == PublicationStatus.SCHEDULED
            ? "小红书内容已完成发布处理，状态：" + draft.getStatus().name()
            : "小红书发布处理未成功，状态：" + draft.getStatus().name() + "，原因：" + Objects.toString(draft.getLastError(), "未知"),
            draft.getStatus() == PublicationStatus.PUBLISHED || draft.getStatus() == PublicationStatus.SCHEDULED);
        return toView(draft);
    }

    public PublicationAsset findDownloadableAsset(String token) {
        PublicationAsset asset = assetRepo.findByAccessToken(token).orElseThrow(() -> new RuntimeException("素材链接不存在"));
        PublicationDraft draft = requiredDraft(asset.getDraftId());
        if (asset.getRevision() != draft.getRevision() || draft.getStatus() != PublicationStatus.PUBLISHING) throw new IllegalStateException("素材链接仅在发布执行期间可访问");
        if (asset.getAccessExpiresAt().isBefore(LocalDateTime.now())) throw new RuntimeException("素材链接已过期");
        return asset;
    }

    public byte[] readAsset(PublicationAsset asset) {
        if (asset.getSnapshotBytes() == null) throw new IllegalStateException("历史素材缺少审核快照，请重新提交");
        return asset.getSnapshotBytes();
    }

    private void verifySnapshot(PublicationDraft draft) {
        List<PublicationAsset> assets = assetRepo.findByDraftIdAndRevisionOrderBySortOrder(draft.getId(), draft.getRevision());
        if (assets.isEmpty()) throw new IllegalStateException("稿件缺少审核图片，请重新提交");
        for (PublicationAsset asset : assets) {
            if (asset.getSnapshotBytes() == null) throw new IllegalStateException("历史稿件缺少图片快照，请重新提交审核");
            if (!asset.getContentHash().equals(bytesHash(asset.getSnapshotBytes()))) throw new IllegalStateException("审核图片快照校验失败");
        }
        if (!draft.getSnapshotHash().equals(snapshotHash(draft))) throw new IllegalStateException("待发布内容已发生变化，需要重新提交审核");
    }

    public PublicationAsset previewAsset(String draftId, String assetId) {
        requiredDraft(draftId);
        return assetRepo.findById(assetId).filter(asset -> draftId.equals(asset.getDraftId()))
            .orElseThrow(() -> new IllegalArgumentException("审核图片不存在"));
    }

    private void saveAssets(PublicationDraft draft, List<Artifact> images) {
        List<byte[]> contents = images.stream().map(image -> workspaceService.readArtifactBytes(draft.getRequesterNodeId(), image.getFileName())).toList();
        for (byte[] bytes : contents) {
            if (!isRasterImage(bytes)) throw new IllegalArgumentException("图片内容已变化，请重新生成有效位图");
            if (bytes.length > 20 * 1024 * 1024) throw new IllegalArgumentException("单张发布图片不能超过 20 MB");
        }
        long additionalBytes = contents.stream().mapToLong(bytes -> bytes.length).sum();
        try (var lease = quota.storageWrite(workspaceFiles.spaceDirectory(), additionalBytes)) {
            for (int i = 0; i < images.size(); i++) {
                Artifact image = images.get(i); PublicationAsset asset = new PublicationAsset();
                asset.setId(UUID.randomUUID().toString()); asset.setDraftId(draft.getId()); asset.setRevision(draft.getRevision());
                asset.setArtifactId(image.getId()); asset.setSourceNodeId(draft.getRequesterNodeId()); asset.setFileName(image.getFileName());
                asset.setSnapshotBytes(contents.get(i)); asset.setContentHash(bytesHash(contents.get(i))); asset.setSortOrder(i);
                asset.setAccessToken(UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""));
                asset.setAccessExpiresAt(LocalDateTime.now().plusDays(7)); assetRepo.save(asset);
            }
            assetRepo.flush();
        }
    }

    private String snapshotHash(PublicationDraft draft) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("title", draft.getTitle()); snapshot.put("content", draft.getContent()); snapshot.put("tags", draft.getTagsJson());
        snapshot.put("visibility", draft.getVisibility()); snapshot.put("original", draft.isOriginalContent());
        snapshot.put("schedule", draft.getScheduleAt()); snapshot.put("timezone", draft.getScheduleTimezone());
        snapshot.put("connection", draft.getTargetConnectionId()); snapshot.put("account", draft.getTargetAccountId()); snapshot.put("generation", draft.getTargetAccountGeneration());
        snapshot.put("images", assetRepo.findViews(draft.getId(), draft.getRevision()).stream().map(PublicationAssetRepository.AssetView::getContentHash).toList());
        return bytesHash(writeJson(snapshot).getBytes(StandardCharsets.UTF_8));
    }

    private String bytesHash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private Artifact resolveImage(String nodeId, String ref) {
        Artifact artifact = artifactRepo.findById(ref).filter(a -> nodeId.equals(a.getNodeId()))
            .orElseGet(() -> artifactRepo.findByNodeIdAndFileName(nodeId, ref).orElse(null));
        if (artifact == null) throw new RuntimeException("找不到图片产物：" + ref);
        if (!"image".equals(artifact.getFileType())) throw new RuntimeException("不是支持的图片文件：" + artifact.getFileName());
        byte[] bytes = workspaceService.readArtifactBytes(nodeId, artifact.getFileName());
        if (!isRasterImage(bytes)) {
            throw new RuntimeException("图片内容不是有效的 PNG、JPEG、WEBP 或 GIF 位图：" + artifact.getFileName());
        }
        return artifact;
    }

    private boolean isRasterImage(byte[] bytes) {
        if (bytes == null) return false;
        if (bytes.length >= 8
                && bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a) return true;
        if (bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8
                && bytes[2] == (byte) 0xff) return true;
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return true;
        if (bytes.length < 6) return false;
        String signature = new String(bytes, 0, 6, StandardCharsets.US_ASCII);
        return "GIF87a".equals(signature) || "GIF89a".equals(signature);
    }

    private PublicationDraft requiredDraft(String id) { return draftRepo.findById(id).orElseThrow(() -> new RuntimeException("待发布稿不存在")); }

    public List<Map<String,Object>> toViews(List<PublicationDraft> drafts) {
        if(drafts.isEmpty())return List.of();
        drafts.forEach(d -> WorkspaceContext.requireSame(d.getWorkspaceId()));
        var assets=assetRepo.findPageViews(drafts.stream().map(PublicationDraft::getId).toList());
        return drafts.stream().map(d -> toView(d,assets.stream().filter(a -> d.getId().equals(a.getDraftId())).toList())).toList();
    }

    private Map<String, Object> toView(PublicationDraft draft) {
        return toView(draft,assetRepo.findViews(draft.getId(),draft.getRevision()));
    }
    private Map<String, Object> toView(PublicationDraft draft,List<? extends PublicationAssetRepository.AssetView> assets) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", draft.getId()); map.put("integrationNodeId", draft.getIntegrationNodeId());
        map.put("requesterNodeId", draft.getRequesterNodeId()); map.put("taskId", draft.getTaskId());
        map.put("title", draft.getTitle()); map.put("content", draft.getContent()); map.put("tags", readTags(draft.getTagsJson()));
        map.put("visibility", draft.getVisibility()); map.put("originalContent", draft.isOriginalContent());
        map.put("scheduleTimezone", draft.getScheduleTimezone());
        map.put("revision", draft.getRevision()); map.put("history", readHistory(draft));
        map.put("targetConnectionId", draft.getTargetConnectionId()); map.put("targetAccountId", draft.getTargetAccountId());
        map.put("targetAccountGeneration", draft.getTargetAccountGeneration());
        map.put("scheduleAt", draft.getScheduleAt()); map.put("status", draft.getStatus().name());
        map.put("rejectionReason", Objects.toString(draft.getRejectionReason(), ""));
        map.put("externalNoteId", Objects.toString(draft.getExternalNoteId(), ""));
        map.put("externalNoteUrl", Objects.toString(draft.getExternalNoteUrl(), ""));
        map.put("lastError", Objects.toString(draft.getLastError(), ""));
        map.put("createdAt", draft.getCreatedAt()); map.put("updatedAt", draft.getUpdatedAt());
        map.put("publishedAt", draft.getPublishedAt()); map.put("version", draft.getVersion());
        map.put("assets", assets.stream().map(a -> Map.of(
            "id", a.getId(), "artifactId", a.getArtifactId(), "fileName", a.getFileName(), "sortOrder", a.getSortOrder(), "previewUrl", "/api/integrations/xiaohongshu/drafts/" + draft.getId() + "/assets/" + a.getId())).toList());
        return map;
    }

    @Transactional
    public Map<String, Object> revise(String draftId, String accountId, Map<String, Object> body) {
        PublicationDraft draft = requiredDraft(draftId);
        xiaohongshu.assertDraftEditor(draft.getIntegrationNodeId(), accountId);
        if (!Set.of(PublicationStatus.PENDING_REVIEW, PublicationStatus.CHANGES_REQUESTED, PublicationStatus.FAILED, PublicationStatus.CANCELLED).contains(draft.getStatus()))
            throw new IllegalStateException("当前稿件状态不能修改；结果未知时必须先人工核对");
        if (!(body.get("version") instanceof Number v) || v.longValue() != draft.getVersion()) throw new IllegalStateException("稿件已更新，请刷新后重试");
        if (!Boolean.TRUE.equals(body.get("confirmAccount"))) throw new IllegalArgumentException("请明确确认当前目标账号后重新提交审核");
        IntegrationConnection target = xiaohongshu.requirePublishIdentity(draft.getIntegrationNodeId());
        appendHistory(draft, "REVISION_SNAPSHOT", accountId, "保留上一版本");
        if (body.containsKey("title")) draft.setTitle(require(Objects.toString(body.get("title"), ""), "标题"));
        if (draft.getTitle().codePointCount(0, draft.getTitle().length()) > 20) throw new IllegalArgumentException("小红书标题不能超过 20 个字符");
        if (body.containsKey("content")) draft.setContent(require(Objects.toString(body.get("content"), ""), "正文"));
        if (body.containsKey("tags")) draft.setTagsJson(writeJson(body.get("tags")));
        if (body.containsKey("visibility")) draft.setVisibility(normalizeVisibility(Objects.toString(body.get("visibility"), "PUBLIC")));
        if (body.containsKey("originalContent")) draft.setOriginalContent(Boolean.TRUE.equals(body.get("originalContent")));
        if (body.containsKey("scheduleAt")) { String date = Objects.toString(body.get("scheduleAt"), ""); draft.setScheduleAt(date.isBlank() ? null : LocalDateTime.parse(date)); }
        if (body.containsKey("scheduleTimezone")) draft.setScheduleTimezone(ZoneId.of(Objects.toString(body.get("scheduleTimezone"), "Asia/Shanghai")).getId());
        validateSchedule(draft);
        List<PublicationAssetRepository.AssetView> previous = assetRepo.findViews(draftId, draft.getRevision());
        List<String> refs = body.get("imageRefs") instanceof List<?> list ? list.stream().map(String::valueOf).toList() : previous.stream().map(PublicationAssetRepository.AssetView::getArtifactId).toList();
        if (refs.isEmpty() || refs.size() > 18) throw new IllegalArgumentException("图片数量须为 1–18 张");
        List<Artifact> images = refs.stream().map(ref -> resolveImage(draft.getRequesterNodeId(), ref)).toList();
        draft.setRevision(draft.getRevision() + 1);
        saveAssets(draft, images);
        pinTarget(draft, target);
        draft.setSnapshotHash(snapshotHash(draft));
        draft.setStatus(PublicationStatus.PENDING_REVIEW); draft.setReviewerAccountId(null); draft.setReviewedAt(null);
        draft.setRejectionReason(null); draft.setLastError(null); draft.setExternalNoteId(null); draft.setExternalNoteUrl(null);
        appendHistory(draft, "RESUBMITTED", accountId, "已重新确认目标账号并提交审核");
        draftRepo.saveAndFlush(draft); return toView(draft);
    }

    public Map<String, Object> cancel(String id, String accountId, String reason) {
        PublicationDraft visible = requiredDraft(id);
        return xiaohongshu.withConnectionLock(visible.getIntegrationNodeId(), () -> {
            PublicationDraft draft = requiredDraft(id); xiaohongshu.assertDraftEditor(draft.getIntegrationNodeId(), accountId);
            if (!Set.of(PublicationStatus.PENDING_REVIEW, PublicationStatus.CHANGES_REQUESTED, PublicationStatus.SCHEDULED, PublicationStatus.FAILED).contains(draft.getStatus()))
                throw new IllegalStateException("该稿件已经执行或结果待核对，无法取消");
            draft.setStatus(PublicationStatus.CANCELLED); appendHistory(draft, "CANCELLED", accountId, require(reason, "取消原因"));
            draftRepo.saveAndFlush(draft); return toView(draft);
        });
    }

    @Transactional
    public Map<String, Object> reconcile(String id, String accountId, boolean published, String noteUrl, String reason) {
        PublicationDraft draft = requiredDraft(id); xiaohongshu.assertPublisher(draft.getIntegrationNodeId(), accountId);
        if (draft.getStatus() != PublicationStatus.NEEDS_RECONCILIATION) throw new IllegalStateException("只有结果未知的稿件需要人工核对");
        require(reason, "核对依据");
        if (published) {
            java.net.URI uri = java.net.URI.create(require(noteUrl, "发布链接"));
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !(uri.getHost().equals("xiaohongshu.com") || uri.getHost().endsWith(".xiaohongshu.com") || uri.getHost().equals("xhslink.com")))
                throw new IllegalArgumentException("请填写小红书 HTTPS 发布链接");
            draft.setExternalNoteUrl(uri.toString()); draft.setPublishedAt(LocalDateTime.now()); draft.setStatus(PublicationStatus.PUBLISHED);
        } else draft.setStatus(PublicationStatus.FAILED);
        draft.setLastError(published ? null : "人工确认未发布：" + reason);
        appendHistory(draft, published ? "RECONCILED_PUBLISHED" : "RECONCILED_NOT_PUBLISHED", accountId, reason);
        draftRepo.saveAndFlush(draft); return toView(draft);
    }

    private void pinTarget(PublicationDraft draft, IntegrationConnection connection) {
        draft.setTargetConnectionId(connection.getId()); draft.setTargetAccountId(connection.getExternalAccountId());
        draft.setTargetAccountGeneration(connection.getAccountGeneration());
    }
    private void validateSchedule(PublicationDraft draft) {
        ZoneId zone = ZoneId.of(draft.getScheduleTimezone());
        if (draft.getScheduleAt() != null && !draft.getScheduleAt().atZone(zone).toInstant().isAfter(Instant.now()))
            throw new IllegalArgumentException("计划发布时间必须晚于当前时间（时区 " + zone + "）");
    }
    private JsonNode readHistory(PublicationDraft draft) {
        try { return objectMapper.readTree(Objects.toString(draft.getHistoryJson(), "[]")); }
        catch (Exception ignored) { return objectMapper.createArrayNode(); }
    }
    private void appendHistory(PublicationDraft draft, String action, String accountId, String reason) {
        audit.recordOrganization(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), accountId, "PUBLICATION_" + action, "publication", draft.getId(), Map.of("revision", draft.getRevision(), "status", draft.getStatus().name()));
        var history = (com.fasterxml.jackson.databind.node.ArrayNode) readHistory(draft);
        Map<String, Object> event = new LinkedHashMap<>(); event.put("action", action); event.put("revision", draft.getRevision());
        event.put("actorAccountId", accountId); event.put("at", LocalDateTime.now().toString()); event.put("reason", reason);
        event.put("status", draft.getStatus()); event.put("rejectionReason", draft.getRejectionReason()); event.put("reviewerAccountId", draft.getReviewerAccountId());
        event.put("title", draft.getTitle()); event.put("content", draft.getContent()); event.put("tags", readTags(draft.getTagsJson()));
        event.put("assets", assetRepo.findViews(draft.getId(), draft.getRevision()).stream().map(a -> Map.of("id", a.getId(), "fileName", a.getFileName(), "contentHash", a.getContentHash())).toList());
        event.put("targetAccountId", draft.getTargetAccountId()); event.put("targetAccountGeneration", draft.getTargetAccountGeneration());
        event.put("scheduleAt", draft.getScheduleAt()); event.put("scheduleTimezone", draft.getScheduleTimezone());
        history.add(objectMapper.valueToTree(event)); draft.setHistoryJson(writeJson(history));
    }

    private String require(String value, String label) { if (value == null || value.isBlank()) throw new RuntimeException(label + "不能为空"); return value.trim(); }
    private String normalizeVisibility(String v) { return Set.of("PUBLIC", "PRIVATE", "MUTUAL_FRIENDS").contains(v) ? v : "PUBLIC"; }
    private String platformVisibility(String v) { return switch (v) { case "PRIVATE" -> "仅自己可见"; case "MUTUAL_FRIENDS" -> "仅互关好友可见"; default -> "公开可见"; }; }
    private String writeJson(Object value) { try { return objectMapper.writeValueAsString(value); } catch (Exception e) { throw new RuntimeException("标签格式错误"); } }
    @SuppressWarnings("unchecked") private List<String> readTags(String json) { try { return json == null ? List.of() : objectMapper.readValue(json, List.class); } catch (Exception e) { return List.of(); } }
    private String snapshotHash(String title, String content, String tags, List<Artifact> artifacts) {
        String seed = title + "\n" + content + "\n" + tags + "\n" + artifacts.stream().map(a -> Objects.toString(a.getContentHash(), "")).reduce("", (a,b) -> a + "|" + b);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private String findText(JsonNode node, String... keys) { if (node == null) return ""; for (String k : keys) { JsonNode v = node.findValue(k); if (v != null && v.isValueNode()) return v.asText(""); } return ""; }
    private String trim(String value, int max) { return value == null ? "" : value.length() <= max ? value : value.substring(0, max); }
    private void notifyRequester(PublicationDraft draft, String content, boolean approved) {
        if (draft.getTaskId() == null || draft.getTaskId().isBlank()) return;
        messageService.createStructuredMessage(draft.getIntegrationNodeId(), draft.getRequesterNodeId(), content,
            MessageType.APPROVAL_RESULT, List.of(), draft.getTaskId(), null, content,
            MessageIntent.APPROVAL_RESULT, null, true,
            writeJson(Map.of("draft_id", draft.getId(), "approved", approved, "status", draft.getStatus().name())), true);
    }
}
