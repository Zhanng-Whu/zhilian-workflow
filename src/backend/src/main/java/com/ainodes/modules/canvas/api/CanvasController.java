package com.ainodes.modules.canvas.api;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.canvas.application.CanvasEditorService;
import com.ainodes.platform.realtime.WebSocketService;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/canvas")
public class CanvasController {

    @Autowired private CanvasEditorService canvasEditorService;
    @Autowired private com.ainodes.modules.canvas.application.BoardService boards;
    @Autowired private WebSocketService webSocketService;

    @PostMapping(value = "/auto-create", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> autoCreate(@RequestBody Map<String, Object> body,
                                        @RequestAttribute(value = "currentAccount", required = false) Account currentAccount,
                                        @RequestHeader(value="If-Match",required=false) String expectedRevision) {
        try {
            String description = body.get("description") == null ? "" : String.valueOf(body.get("description"));
            String requestId = body.get("requestId") == null ? "" : String.valueOf(body.get("requestId"));
            String ownerAccountId = currentAccount != null ? currentAccount.getId() : null;
            return ResponseEntity.ok(canvasEditorService.autoCreate(description, ownerAccountId,
                progressSink(requestId),expectedRevision));
        } catch (org.springframework.web.server.ResponseStatusException e) { throw e;
        } catch (org.springframework.dao.ConcurrencyFailureException | jakarta.persistence.PessimisticLockException | org.hibernate.exception.LockAcquisitionException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"其他成员正在更新面板，请重新规划后再执行",e);
        } catch (Exception e) {
            String requestId = body.get("requestId") == null ? "" : String.valueOf(body.get("requestId"));
            webSocketService.pushCanvasGenerationProgress(requestId, "生成失败", e.getMessage(), 100, "FAILED");
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping(value = "/auto-create", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> autoCreateWithFiles(@RequestParam("description") String description,
                                                 @RequestParam(value = "requestId", required = false) String requestId,
                                                 @RequestParam(value = "files", required = false) List<MultipartFile> files,
                                                 @RequestAttribute(value = "currentAccount", required = false) Account currentAccount,
                                        @RequestHeader(value="If-Match",required=false) String expectedRevision) {
        try {
            String ownerAccountId = currentAccount != null ? currentAccount.getId() : null;
            String enrichedDescription = appendUploadedFileContext(description, files);
            return ResponseEntity.ok(canvasEditorService.autoCreate(enrichedDescription, ownerAccountId,
                progressSink(requestId),expectedRevision));
        } catch (org.springframework.web.server.ResponseStatusException e) { throw e;
        } catch (org.springframework.dao.ConcurrencyFailureException | jakarta.persistence.PessimisticLockException | org.hibernate.exception.LockAcquisitionException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"其他成员正在更新面板，请重新规划后再执行",e);
        } catch (Exception e) {
            webSocketService.pushCanvasGenerationProgress(requestId, "生成失败", e.getMessage(), 100, "FAILED");
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private CanvasEditorService.ProgressSink progressSink(String requestId) {
        return (phase, detail, progress, status) ->
            webSocketService.pushCanvasGenerationProgress(requestId, phase, detail, progress, status);
    }

    /** 第一步：根据指令 + 当前画布生成可预览的操作清单（不落库）。 */
    @PostMapping("/plan")
    public ResponseEntity<?> plan(@RequestBody Map<String, Object> body,
                                  @RequestAttribute(value = "currentAccount", required = false) Account currentAccount,
                                        @RequestHeader(value="If-Match",required=false) String expectedRevision) {
        try {
            String description = body.get("description") == null ? "" : String.valueOf(body.get("description"));
            String ownerAccountId = currentAccount != null ? currentAccount.getId() : null;
            boards.requireCurrentRevision(expectedRevision);
            long revision=com.ainodes.modules.canvas.application.BoardService.parseRevision(expectedRevision);
            var plan=canvasEditorService.plan(description, ownerAccountId);
            boards.requireCurrentRevision(expectedRevision);
            return ResponseEntity.ok().eTag(Long.toString(revision)).body(Map.of("summary",plan.summary(),"operations",plan.operations(),"warnings",plan.warnings(),"expectedRevision",revision));
        } catch (org.springframework.web.server.ResponseStatusException e) { throw e;
        } catch (org.springframework.dao.ConcurrencyFailureException | jakarta.persistence.PessimisticLockException | org.hibernate.exception.LockAcquisitionException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"其他成员正在更新面板，请重新规划后再执行",e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 第二步：执行已确认的操作清单，返回完整新画布。 */
    @PostMapping("/apply")
    public ResponseEntity<?> apply(@RequestBody Map<String, Object> body,
                                   @RequestAttribute(value = "currentAccount", required = false) Account currentAccount,
                                        @RequestHeader(value="If-Match",required=false) String expectedRevision) {
        try {
            Object opsRaw = body.get("operations");
            List<?> operations = opsRaw instanceof List<?> list ? list : List.of();
            String ownerAccountId = currentAccount != null ? currentAccount.getId() : null;
            return boards.mutate(expectedRevision,()->ResponseEntity.ok(canvasEditorService.apply(operations, ownerAccountId)));
        } catch (org.springframework.web.server.ResponseStatusException e) { throw e;
        } catch (org.springframework.dao.ConcurrencyFailureException | jakarta.persistence.PessimisticLockException | org.hibernate.exception.LockAcquisitionException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"其他成员正在更新面板，请重新规划后再执行",e);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private String appendUploadedFileContext(String description, List<MultipartFile> files) {
        if (files == null || files.isEmpty()) return description;
        StringBuilder sb = new StringBuilder(description == null ? "" : description.trim());
        sb.append("\n\n【用户上传的创造参考文档】\n");
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            String fileName = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();
            sb.append("\n## 文件：").append(fileName)
                .append("（").append(file.getSize()).append(" bytes）\n");
            try {
                String text = extractUploadedText(file);
                sb.append(truncate(text, 30000)).append("\n");
            } catch (Exception e) {
                sb.append("该文件无法提取文本内容，请仅根据文件名和用户描述参考。读取错误：")
                    .append(e.getMessage()).append("\n");
            }
        }
        sb.append("\n请在生成组织结构时优先参考这些上传文档中的目标、约束、角色和业务信息。");
        return sb.toString();
    }

    private String extractUploadedText(MultipartFile file) throws Exception {
        String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (fileName.endsWith(".docx")) {
            try (XWPFDocument doc = new XWPFDocument(file.getInputStream())) {
                StringBuilder sb = new StringBuilder();
                doc.getParagraphs().forEach(p -> {
                    String text = p.getText();
                    if (text != null && !text.isBlank()) sb.append(text).append("\n");
                });
                doc.getTables().forEach(table -> table.getRows().forEach(row -> {
                    row.getTableCells().forEach(cell -> sb.append(cell.getText()).append("\t"));
                    sb.append("\n");
                }));
                return sb.toString().isBlank() ? "（docx 文档未提取到文本）" : sb.toString();
            }
        }
        return new String(file.getBytes(), StandardCharsets.UTF_8);
    }

    private String truncate(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return text.substring(0, maxChars) + "\n...（内容过长，已截断）";
    }
}
