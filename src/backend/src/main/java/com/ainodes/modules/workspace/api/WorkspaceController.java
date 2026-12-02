package com.ainodes.modules.workspace.api;

import com.ainodes.modules.workspace.domain.Artifact;
import com.ainodes.modules.workspace.infrastructure.persistence.ArtifactRepository;
import com.ainodes.modules.workspace.application.DocxService;
import com.ainodes.modules.workspace.application.WorkspaceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

@RestController
@RequestMapping("/api/nodes/{nodeId}/artifacts")
public class WorkspaceController {

    @Autowired private ArtifactRepository artifactRepo;
    @Autowired private WorkspaceService workspaceService;
    @Autowired private DocxService docxService;

    @GetMapping
    public ResponseEntity<?> listArtifacts(@PathVariable String nodeId) {
        // 先把磁盘上的文件同步到 DB，确保即使是 execute_command 创建的、
        // 或内存数据库重启后丢失记录的文件也能显示出来
        try {
            workspaceService.syncArtifactsFromFilesystem(nodeId);
            return ResponseEntity.ok(workspaceService.listArtifacts(nodeId));
        } catch (Exception e) {
            return ResponseEntity.ok(workspaceService.listArtifactsFromFilesystem(nodeId));
        }
    }

    @GetMapping("/{artifactId}")
    public ResponseEntity<Artifact> getArtifact(@PathVariable String nodeId,
                                                  @PathVariable String artifactId) {
        return artifactRepo.findById(artifactId)
            .filter(a -> a.getNodeId().equals(nodeId))
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{artifactId}/versions")
    public ResponseEntity<?> getVersions(@PathVariable String nodeId,@PathVariable String artifactId) {
        return artifactRepo.findById(artifactId).filter(a->a.getNodeId().equals(nodeId))
            .map(a->ResponseEntity.ok(workspaceService.listVersions(a))).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping({"/{artifactId}/content", "/{artifactId}/download"})
    public ResponseEntity<?> getArtifactContent(@PathVariable String nodeId,@PathVariable String artifactId,
            @RequestParam(required=false) Integer version) {
        if(workspaceService.isVirtualArtifactId(artifactId)) {
            if(version!=null)return ResponseEntity.status(404).body(Map.of("error","该文件没有可核验的版本记录"));
            return artifactContentResponse(nodeId,workspaceService.fileNameFromVirtualArtifactId(artifactId));
        }
        return artifactRepo.findById(artifactId).filter(a->a.getNodeId().equals(nodeId))
            .map(a->contentResponse(a.getFileName(),workspaceService.readVersion(a,version)))
            .orElse(ResponseEntity.notFound().build());
    }
    public ResponseEntity<?> getArtifactContent(String nodeId,String artifactId) { return getArtifactContent(nodeId,artifactId,null); }

    @PostMapping("/upload")
    public ResponseEntity<?> uploadFile(@PathVariable String nodeId,
                                         @RequestParam("file") MultipartFile file,
                                         @RequestParam(value = "sourceNodeId", required = false) String sourceNodeId) {
        try {
            String fileName = file.getOriginalFilename();
            Artifact artifact = workspaceService.saveArtifactBytes(
                nodeId, fileName, file.getBytes(), sourceNodeId == null || sourceNodeId.isBlank() ? nodeId : sourceNodeId);
            return ResponseEntity.ok(artifact);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{artifactId}")
    public ResponseEntity<?> deleteArtifact(@PathVariable String nodeId,
                                            @PathVariable String artifactId) {
        try {
            workspaceService.deleteArtifact(nodeId, artifactId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * 将工作区文件转换为 Word (.docx) 格式下载。
     * 支持 Markdown 和纯文本文件。
     */
    @GetMapping("/{artifactId}/docx")
    public ResponseEntity<?> downloadAsDocx(@PathVariable String nodeId,
                                            @PathVariable String artifactId,
                                            @RequestParam(required=false) Integer version) {
        try {
            String fileName = resolveArtifactFileName(nodeId, artifactId);
            if (fileName == null) return ResponseEntity.notFound().build();
            String baseName = fileName.replaceAll("\\.[^.]+$", "");
            String docxName = baseName + ".docx";
            byte[] docxBytes;
            if (fileName.toLowerCase().endsWith(".docx")) {
                docxBytes = readRequested(nodeId,artifactId,fileName,version);
                docxName = fileName;
            } else {
                String content = new String(readRequested(nodeId,artifactId,fileName,version),StandardCharsets.UTF_8);
                docxBytes = docxService.convertMarkdownToDocx(content, baseName);
            }
            docxService.validateDocx(docxBytes);

            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment()
                        .filename(downloadFileName(docxName), StandardCharsets.UTF_8)
                        .build().toString())
                .contentLength(docxBytes.length)
                .contentType(MediaType.valueOf(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .body(docxBytes);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", "Word 下载失败: " + e.getMessage()));
        }
    }

    @GetMapping("/{artifactId}/preview")
    public ResponseEntity<?> previewDocx(@PathVariable String nodeId,
                                         @PathVariable String artifactId,
                                            @RequestParam(required=false) Integer version) {
        try {
            String fileName = resolveArtifactFileName(nodeId, artifactId);
            if (fileName == null) return ResponseEntity.notFound().build();
            if (!fileName.toLowerCase().endsWith(".docx")) {
                return ResponseEntity.badRequest().body(Map.of("error", "该文件不是 Word 文档"));
            }
            byte[] bytes = readRequested(nodeId,artifactId,fileName,version);
            return ResponseEntity.ok(Map.of(
                "fileName", fileName,
                "blocks", docxService.extractPreviewBlocks(bytes)
            ));
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", "Word 预览失败: " + e.getMessage()));
        }
    }

    public ResponseEntity<?> downloadAsDocx(String nodeId,String artifactId){return downloadAsDocx(nodeId,artifactId,null);}
    public ResponseEntity<?> previewDocx(String nodeId,String artifactId){return previewDocx(nodeId,artifactId,null);}
    private byte[] readRequested(String nodeId,String artifactId,String name,Integer version) {
        if(workspaceService.isVirtualArtifactId(artifactId)) {
            if(version!=null)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"缺少版本记录");
            return workspaceService.readArtifactBytes(nodeId,name);
        }
        Artifact a=artifactRepo.findById(artifactId).filter(v->v.getNodeId().equals(nodeId))
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        return workspaceService.readVersion(a,version);
    }
    private ResponseEntity<?> artifactContentResponse(String nodeId,String fileName) {
        return contentResponse(fileName,workspaceService.readArtifactBytes(nodeId,fileName));
    }
    private ResponseEntity<?> contentResponse(String fileName,byte[] bytes) {
        if(fileName.toLowerCase().endsWith(".docx"))docxService.validateDocx(bytes);
        MediaType mime=MediaTypeFactory.getMediaType(fileName).orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
            .filename(downloadFileName(fileName),StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noStore())
            .contentLength(bytes.length).contentType(mime).body(bytes);
    }

    private String resolveArtifactFileName(String nodeId, String artifactId) {
        if (workspaceService.isVirtualArtifactId(artifactId)) {
            return workspaceService.fileNameFromVirtualArtifactId(artifactId);
        }
        return artifactRepo.findById(artifactId)
            .filter(a -> a.getNodeId().equals(nodeId))
            .map(Artifact::getFileName)
            .orElse(null);
    }

    private String downloadFileName(String fileName) {
        return Path.of(fileName.replace('\\', '/')).getFileName().toString();
    }
}
