package com.ainodes.modules.humaninteraction.api;

import com.ainodes.modules.humaninteraction.application.HumanRequestService;
import com.ainodes.modules.humaninteraction.domain.HumanRequest;
import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.workspace.application.WorkspaceService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/human-requests")
public class HumanRequestController {
    private final HumanRequestService humanRequests;
    private final WorkspaceService workspace;

    public HumanRequestController(HumanRequestService humanRequests, WorkspaceService workspace) {
        this.humanRequests = humanRequests;
        this.workspace = workspace;
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestParam String humanNodeId,
                                  @RequestAttribute(value = "currentAccount", required = false) Account account) {
        try {
            return ResponseEntity.ok(humanRequests.listForHuman(humanNodeId, account));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping(value = "/{id}/respond", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> respond(@PathVariable String id,
                                     @RequestParam String humanNodeId,
                                     @RequestParam(required = false) String content,
                                     @RequestParam(required = false) String credentialRef,
                                     @RequestPart(value = "files", required = false) List<MultipartFile> files,
                                     @RequestAttribute(value = "currentAccount", required = false) Account account) {
        try {
            boolean hasFiles = files != null && files.stream().anyMatch(file -> file != null && !file.isEmpty());
            HumanRequest request = humanRequests.validateResponseAttempt(
                id, humanNodeId, account, content, credentialRef, hasFiles);
            List<String> artifacts = new ArrayList<>();
            if (files != null) {
                for (MultipartFile file : files) {
                    if (file == null || file.isEmpty()) continue;
                    String baseName = safeBaseName(file.getOriginalFilename());
                    String targetName = "inputs/" + shortId(request.getTaskId()) + "/"
                        + shortId(request.getId()) + "/" + baseName;
                    artifacts.add(workspace.saveArtifactBytes(request.getRequesterNodeId(), targetName,
                        file.getBytes(), humanNodeId).getFileName());
                }
            }
            return ResponseEntity.ok(humanRequests.respond(id, humanNodeId, account,
                content, credentialRef, artifacts));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private String safeBaseName(String fileName) {
        String value = fileName == null || fileName.isBlank() ? "attachment.bin" : fileName;
        value = value.replace('\\', '/');
        String base = value.substring(value.lastIndexOf('/') + 1).trim();
        if (base.isBlank() || ".".equals(base) || "..".equals(base)) return "attachment.bin";
        return Path.of(base).getFileName().toString();
    }

    private String shortId(String value) {
        return value == null ? "unknown" : value.substring(0, Math.min(8, value.length()));
    }
}
