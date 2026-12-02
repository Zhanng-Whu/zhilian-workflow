package com.ainodes.modules.integration.xiaohongshu.api;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuService;
import com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuCacheService;
import com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuReplyService;
import com.ainodes.modules.publication.application.PublicationService;
import com.ainodes.modules.publication.domain.PublicationAsset;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/integrations/xiaohongshu")
public class XiaohongshuController {
    private final XiaohongshuService service;
    private final XiaohongshuCacheService cache;
    private final PublicationService publications;
    private final XiaohongshuReplyService replies;
    @org.springframework.beans.factory.annotation.Autowired private com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuReviewBrowseService review;
    public XiaohongshuController(XiaohongshuService service, XiaohongshuCacheService cache,
                                 PublicationService publications,
                                 XiaohongshuReplyService replies) {
        this.service = service; this.cache = cache; this.publications = publications; this.replies = replies;
    }

    @GetMapping("/{nodeId}/status") public ResponseEntity<?> status(@PathVariable String nodeId,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return execute(() -> cache.status(nodeId, refresh));
    }
    @PostMapping("/{nodeId}/login/qrcode") public ResponseEntity<?> qrcode(@PathVariable String nodeId) { return execute(() -> service.loginQrCode(nodeId)); }
    @PostMapping("/{nodeId}/login/reset") public ResponseEntity<?> resetLogin(@PathVariable String nodeId) {
        return execute(() -> { Map<String, Object> result = service.resetLogin(nodeId); cache.clear(nodeId); return result; });
    }
    @GetMapping("/{nodeId}/search") public ResponseEntity<?> search(@PathVariable String nodeId,
            @RequestParam String keyword, @RequestParam(required = false) String filters, @RequestParam(defaultValue = "false") boolean refresh) {
        return execute(() -> cache.search(nodeId, keyword, parseFilters(filters), refresh));
    }
    @GetMapping("/{nodeId}/notes/{noteRef}") public ResponseEntity<?> note(@PathVariable String nodeId, @PathVariable String noteRef,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return execute(() -> cache.note(nodeId, noteRef, refresh));
    }
    @GetMapping("/{nodeId}/profile") public ResponseEntity<?> profile(@PathVariable String nodeId,
            @RequestParam(defaultValue = "false") boolean refresh) {
        return execute(() -> cache.profile(nodeId, refresh));
    }
    @GetMapping("/{nodeId}/capabilities") public ResponseEntity<?> capabilities(@PathVariable String nodeId) { return execute(() -> service.capabilities(nodeId)); }
    @GetMapping("/{nodeId}/notes/{noteRef}/comments") public ResponseEntity<?> comments(@PathVariable String nodeId, @PathVariable String noteRef,
        @RequestParam(defaultValue = "false") boolean refresh) { return execute(() -> cache.comments(nodeId, noteRef, refresh)); }
    @GetMapping("/{nodeId}/notifications") public ResponseEntity<?> notifications(@PathVariable String nodeId) { return execute(() -> service.notifications(nodeId)); }
    @GetMapping("/{nodeId}/drafts") public ResponseEntity<?> drafts(@PathVariable String nodeId) { return legacyList(execute(() -> publications.listForNode(nodeId)),nodeId,"drafts"); }
    @GetMapping("/{nodeId}/reply-drafts") public ResponseEntity<?> replyDrafts(@PathVariable String nodeId) { return legacyList(execute(() -> replies.list(nodeId)),nodeId,"reply-drafts"); }

    @PostMapping("/{nodeId}/drafts")
    public ResponseEntity<?> createDraft(@PathVariable String nodeId, @RequestBody Map<String, Object> body) {
        return execute(() -> publications.createPending(str(body, "requesterNodeId"), nodeId, str(body, "taskId"),
            str(body, "title"), str(body, "content"), strings(body.get("imageRefs")), strings(body.get("tags")),
            str(body, "visibility"), Boolean.TRUE.equals(body.get("originalContent")), date(body.get("scheduleAt"))));
    }

    @GetMapping("/{nodeId}/drafts/page") public ResponseEntity<?> draftPage(@PathVariable String nodeId,
            @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) String before,@RequestParam(defaultValue="ALL") String status) {
        return execute(() -> review.publications(nodeId,limit,before,status));
    }
    @GetMapping("/{nodeId}/reply-drafts/page") public ResponseEntity<?> replyPage(@PathVariable String nodeId,
            @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) String before,@RequestParam(defaultValue="ALL") String status) {
        return execute(() -> review.replies(nodeId,limit,before,status));
    }
    private ResponseEntity<?> legacyList(ResponseEntity<?> response,String nodeId,String type) {
        return ResponseEntity.status(response.getStatusCode()).header("X-Result-Limit","50")
            .header("Link","</api/integrations/xiaohongshu/"+nodeId+"/"+type+"/page>; rel=\"collection\"").body(response.getBody());
    }

    @PostMapping("/drafts/{draftId}/reject")
    public ResponseEntity<?> reject(@PathVariable String draftId, @RequestBody Map<String, Object> body,
            @RequestAttribute("currentAccount") Account account) {
        return execute(() -> publications.reject(draftId, account.getId(), str(body, "reason")));
    }

    @PostMapping("/drafts/{draftId}/approve-and-publish")
    public ResponseEntity<?> approve(@PathVariable String draftId, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> publications.approveAndPublish(draftId, account.getId()));
    }

    @PostMapping("/reply-drafts/{draftId}/reject")
    public ResponseEntity<?> rejectReply(@PathVariable String draftId, @RequestBody Map<String, Object> body,
            @RequestAttribute("currentAccount") Account account) {
        return execute(() -> replies.reject(draftId, account.getId(), str(body, "reason")));
    }

    @PostMapping("/reply-drafts/{draftId}/approve-and-send")
    public ResponseEntity<?> approveReply(@PathVariable String draftId, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> replies.approve(draftId, account.getId()));
    }

    @PatchMapping("/drafts/{draftId}") public ResponseEntity<?> revise(@PathVariable String draftId,
            @RequestBody Map<String, Object> body, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> publications.revise(draftId, account.getId(), body));
    }
    @PostMapping("/drafts/{draftId}/cancel") public ResponseEntity<?> cancel(@PathVariable String draftId,
            @RequestBody Map<String, Object> body, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> publications.cancel(draftId, account.getId(), str(body, "reason")));
    }
    @PostMapping("/drafts/{draftId}/reconcile") public ResponseEntity<?> reconcile(@PathVariable String draftId,
            @RequestBody Map<String, Object> body, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> { if (!(body.get("published") instanceof Boolean)) throw new IllegalArgumentException("请明确填写是否已发布");
            return publications.reconcile(draftId, account.getId(), Boolean.TRUE.equals(body.get("published")), str(body, "noteUrl"), str(body, "reason")); });
    }
    @PatchMapping("/reply-drafts/{draftId}") public ResponseEntity<?> reviseReply(@PathVariable String draftId,
            @RequestBody Map<String, Object> body, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> replies.revise(draftId, account.getId(), body));
    }
    @PostMapping("/reply-drafts/{draftId}/reconcile") public ResponseEntity<?> reconcileReply(@PathVariable String draftId,
            @RequestBody Map<String, Object> body, @RequestAttribute("currentAccount") Account account) {
        return execute(() -> { if (!(body.get("sent") instanceof Boolean)) throw new IllegalArgumentException("请明确填写是否已发送");
            return replies.reconcile(draftId, account.getId(), Boolean.TRUE.equals(body.get("sent")), str(body, "reason")); });
    }

    @GetMapping("/drafts/{draftId}/assets/{assetId}")
    public ResponseEntity<?> preview(@PathVariable String draftId, @PathVariable String assetId) {
        try {
            PublicationAsset asset = publications.previewAsset(draftId, assetId);
            byte[] bytes = publications.readAsset(asset);
            return ResponseEntity.ok().contentType(mediaType(asset.getFileName())).contentLength(bytes.length)
                .cacheControl(CacheControl.noStore()).body(bytes);
        } catch (Exception e) { return ResponseEntity.notFound().build(); }
    }

    @GetMapping("/assets/{workspaceId}/{token}")
    public ResponseEntity<?> asset(@PathVariable String workspaceId, @PathVariable String token) {
        try {
            com.ainodes.platform.tenancy.WorkspaceContext.requireSame(workspaceId);
            PublicationAsset asset = publications.findDownloadableAsset(token);
            MediaType type = mediaType(asset.getFileName());
            byte[] bytes = publications.readAsset(asset);
            return ResponseEntity.ok().contentType(type).contentLength(bytes.length)
                .cacheControl(CacheControl.noStore()).body(bytes);
        } catch (Exception e) { return ResponseEntity.notFound().build(); }
    }

    private ResponseEntity<?> execute(java.util.concurrent.Callable<?> action) {
        try { return ResponseEntity.ok(action.call()); }
        catch (XiaohongshuService.AuthenticationRequiredException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "error", e.getMessage(), "authStatus", e.getAuthStatus().name()));
        }
        catch (org.springframework.web.server.ResponseStatusException e) { return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", Objects.toString(e.getReason(), "无权访问"))); }
        catch (SecurityException e) { return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "无权执行此操作")); }
        catch (Exception e) { return ResponseEntity.badRequest().body(Map.of("error", Objects.toString(e.getMessage(), "操作失败"))); }
    }
    private Map<String, Object> parseFilters(String value) {
        if (value == null || value.isBlank()) return Map.of();
        try { return new com.fasterxml.jackson.databind.ObjectMapper().readValue(value, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}); }
        catch (Exception e) { throw new IllegalArgumentException("筛选参数须为 JSON 对象"); }
    }
    private String str(Map<String, Object> map, String key) { Object value = map.get(key); return value == null ? null : String.valueOf(value); }
    private List<String> strings(Object value) { if (!(value instanceof List<?> list)) return List.of(); return list.stream().filter(Objects::nonNull).map(String::valueOf).toList(); }
    private LocalDateTime date(Object value) { if (value == null || String.valueOf(value).isBlank()) return null; return LocalDateTime.parse(String.valueOf(value)); }
    private MediaType mediaType(String name) { String lower = name.toLowerCase(); if (lower.endsWith(".png")) return MediaType.IMAGE_PNG; if (lower.endsWith(".gif")) return MediaType.IMAGE_GIF; if (lower.endsWith(".webp")) return MediaType.parseMediaType("image/webp"); return MediaType.IMAGE_JPEG; }
}
