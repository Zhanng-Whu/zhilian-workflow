package com.ainodes.modules.workspace.application;

import com.ainodes.modules.workspace.domain.Artifact;
import com.ainodes.modules.workspace.infrastructure.persistence.ArtifactRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class WorkspaceService {

    @Value("${workspace.root-path:./workspaces}")
    private String workspaceRoot;

    @Value("${workspace.max-versions-per-file:10}")
    private int maxVersionsPerFile;

    public String getWorkspaceRoot() {
        return workspaceRoot;
    }

    @Autowired
    private com.ainodes.platform.tenancy.WorkspaceQuotaService quota;
    @Autowired
    private com.ainodes.platform.tenancy.WorkspaceFiles workspaceFiles;
    @Autowired
    private ArtifactRepository artifactRepo;

    @Autowired
    private ContainerService containerService;
    @Autowired private ArtifactVersionStore versions;
    @Autowired private com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository tasks;

    @Transactional
    public Artifact saveArtifact(String nodeId, String fileName, String content) {
        return saveArtifact(nodeId, fileName, content, nodeId);
    }

    @Transactional
    public Artifact saveArtifact(String nodeId, String fileName, String content, String sourceNodeId) {
        try {
            return doSaveArtifact(nodeId, fileName, content, sourceNodeId);
        } catch (RuntimeException e) {
            if (e.getCause() instanceof java.nio.file.AccessDeniedException) {
                // execute_command 在容器内以 root 创建的文件/目录归 root 所有，宿主机后端无权写入。
                // 先尝试宿主机 chmod（同属主时有效），失败再让容器内 root 执行 chmod，然后重试。
                try {
                    Path dir = workspaceFiles.directory(nodeId);
                    new ProcessBuilder("chmod", "-R", "a+rwX", dir.toString())
                        .redirectErrorStream(true).start().waitFor();
                } catch (Exception ignored) { /* 非属主时会失败，下面用容器内 root 兜底 */ }
                containerService.fixWorkspacePermissions(nodeId);
                try {
                    return doSaveArtifact(nodeId, fileName, content, sourceNodeId);
                } catch (Exception retryEx) {
                    throw new RuntimeException("修复权限后仍无法保存文件: " + retryEx.getMessage(), retryEx);
                }
            }
            throw e;
        }
    }

    @Transactional
    public Artifact saveArtifactBytes(String nodeId, String fileName, byte[] content, String sourceNodeId) {
        try {
            return doSaveArtifactBytes(nodeId, fileName, content, sourceNodeId);
        } catch (RuntimeException e) {
            if (e.getCause() instanceof java.nio.file.AccessDeniedException) {
                try {
                    Path dir = workspaceFiles.directory(nodeId);
                    new ProcessBuilder("chmod", "-R", "a+rwX", dir.toString())
                        .redirectErrorStream(true).start().waitFor();
                } catch (Exception ignored) { }
                containerService.fixWorkspacePermissions(nodeId);
                try {
                    return doSaveArtifactBytes(nodeId, fileName, content, sourceNodeId);
                } catch (Exception retryEx) {
                    throw new RuntimeException("修复权限后仍无法保存文件: " + retryEx.getMessage(), retryEx);
                }
            }
            throw e;
        }
    }

    private Artifact doSaveArtifact(String nodeId, String fileName, String content, String sourceNodeId) {
        return doSaveArtifactBytes(nodeId, fileName, content.getBytes(java.nio.charset.StandardCharsets.UTF_8), sourceNodeId);
    }

    private Artifact doSaveArtifactBytes(String nodeId, String fileName, byte[] content, String sourceNodeId) {
        workspaceFiles.directory(nodeId);
        if (sourceNodeId != null && !sourceNodeId.isBlank()) workspaceFiles.directory(sourceNodeId);
        try (var lease = quota.storageWrite(workspaceFiles.spaceDirectory(), Math.multiplyExact(content.length, 3L))) {
            String safeFileName = safeRelativeName(fileName);
            if(safeFileName.startsWith("tasks/")) {
                var taskPath=java.util.regex.Pattern.compile("^tasks/([A-Za-z0-9_-]{1,100})/r([1-9][0-9]*)/.+").matcher(safeFileName);
                if(!taskPath.matches() || tasks.findById(taskPath.group(1)).filter(t->t.getInstructionRevision()>=Integer.parseInt(taskPath.group(2))).isEmpty())
                    throw new SecurityException("任务文件归属不存在或无权访问");
            }
            String contentHash = sha256(content);
            Path dir = workspaceFiles.directory(nodeId);
            Files.createDirectories(dir);
            Path filePath = resolveWorkspaceFile(nodeId, safeFileName);
            if (filePath.getParent() != null) {
                Files.createDirectories(filePath.getParent());
            }

            Artifact existing = findArtifact(nodeId, safeFileName);

            if (existing != null && Files.exists(filePath)) {
                String existingHash = existing.getContentHash();
                if(versions!=null) {
                    byte[] previous=Files.readAllBytes(filePath);
                    if(existingHash==null || existingHash.isBlank())existing.setContentHash(sha256(previous));
                    versions.capture(existing,previous);
                }
                if (existingHash == null || existingHash.isBlank()) {
                    existingHash = sha256(Files.readAllBytes(filePath));
                }
                if (contentHash.equals(existingHash)) {
                    existing.setContentHash(contentHash);
                    existing.setFileSize(content.length);
                    existing.setSourceNodeId(sourceNodeId);
                    existing.setSourceContentHash(null);
                    existing.setTransformSignature(null);
                    return artifactRepo.save(existing);
                }
                Path versionsDir = dir.resolve(".versions");
                Path versionPath = versionsDir.resolve(safeFileName + ".v" + existing.getVersion()).normalize();
                if (versionPath.getParent() != null) {
                    Files.createDirectories(versionPath.getParent());
                }
                workspaceFiles.rejectSymlinks(versionPath);
                Files.copy(filePath, versionPath,
                        StandardCopyOption.REPLACE_EXISTING);
                pruneVersions(versionPath);
                existing.setVersion(existing.getVersion() + 1);
                existing.setUpdatedAt(LocalDateTime.now());
                existing.setFileSize(content.length);
                existing.setSourceNodeId(sourceNodeId);
                existing.setContentHash(contentHash);
                existing.setSourceContentHash(null);
                existing.setTransformSignature(null);
                TransactionalFileWriter.write(filePath, content);
                Artifact saved=artifactRepo.save(existing);
                if(versions!=null){artifactRepo.flush();versions.capture(saved,content);}
                return saved;
            } else {
                Artifact artifact = new Artifact();
                artifact.setId(UUID.randomUUID().toString());
                artifact.setNodeId(nodeId);
                artifact.setFileName(safeFileName);
                var taskPath=java.util.regex.Pattern.compile("^tasks/([A-Za-z0-9_-]{1,100})/r([1-9][0-9]*)/.*").matcher(safeFileName);
                if(taskPath.matches()){artifact.setTaskId(taskPath.group(1));artifact.setInstructionRevision(Integer.parseInt(taskPath.group(2)));}
                artifact.setFileType(detectFileType(safeFileName));
                artifact.setSourceNodeId(sourceNodeId);
                artifact.setContentHash(contentHash);
                artifact.setVersion(1);
                artifact.setFileSize(content.length);
                artifact.setCreatedAt(LocalDateTime.now());
                artifact.setUpdatedAt(LocalDateTime.now());
                TransactionalFileWriter.write(filePath, content);
                Artifact saved=artifactRepo.save(artifact);
                if(versions!=null){artifactRepo.flush();versions.capture(saved,content);}
                return saved;
            }
        } catch (IOException e) {
            throw new RuntimeException("保存文件失败: " + e.getMessage(), e);
        }
    }

    public Artifact transferArtifact(String fromNodeId, String toNodeId, String fileName) {
        byte[] content = readArtifactBytes(fromNodeId, fileName);
        Artifact source = findArtifact(fromNodeId, safeRelativeName(fileName));
        Artifact artifact = saveArtifactBytes(toNodeId, fileName, content, fromNodeId);
        artifact.setSourceNodeId(fromNodeId);
        if (source != null) {
            artifact.setSourceContentHash(source.getSourceContentHash());
            artifact.setTransformSignature(source.getTransformSignature());
        }
        return artifactRepo.save(artifact);
    }

    public Artifact saveDerivedArtifactBytes(String nodeId, String fileName, byte[] content,
                                             String sourceNodeId, String sourceContentHash,
                                             String transformSignature) {
        Artifact artifact = saveArtifactBytes(nodeId, fileName, content, sourceNodeId);
        artifact.setSourceContentHash(sourceContentHash);
        artifact.setTransformSignature(transformSignature);
        return artifactRepo.save(artifact);
    }

    public Optional<Artifact> findReusableDerivedArtifact(String nodeId, String fileName,
                                                           String sourceContentHash,
                                                           String transformSignature) {
        String safeFileName = safeRelativeName(fileName);
        Artifact artifact = findArtifact(nodeId, safeFileName);
        if (artifact == null
                || !Objects.equals(sourceContentHash, artifact.getSourceContentHash())
                || !Objects.equals(transformSignature, artifact.getTransformSignature())) {
            return Optional.empty();
        }
        Path filePath = resolveWorkspaceFile(nodeId, safeFileName);
        if (!Files.exists(filePath)) return Optional.empty();
        try {
            String actualHash = sha256(Files.readAllBytes(filePath));
            if (!Objects.equals(actualHash, artifact.getContentHash())) return Optional.empty();
            return Optional.of(artifact);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public String contentHash(String nodeId, String fileName) {
        return sha256(readArtifactBytes(nodeId, fileName));
    }

    public String readArtifact(String nodeId, String fileName) {
        try {
            Path filePath = resolveWorkspaceFile(nodeId, fileName);
            if (!Files.exists(filePath)) {
                throw new RuntimeException("文件不存在: " + fileName);
            }
            return Files.readString(filePath);
        } catch (IOException e) {
            throw new RuntimeException("读取文件失败: " + e.getMessage(), e);
        }
    }

    public byte[] readArtifactBytes(String nodeId, String fileName) {
        try {
            Path filePath = resolveWorkspaceFile(nodeId, fileName);
            if (!Files.exists(filePath)) {
                throw new RuntimeException("文件不存在: " + fileName);
            }
            return Files.readAllBytes(filePath);
        } catch (IOException e) {
            throw new RuntimeException("读取文件失败: " + e.getMessage(), e);
        }
    }

    public byte[] readVersion(Artifact artifact,Integer version) {
        int requested=version==null?artifact.getVersion():version;
        if(requested<1)throw new IllegalArgumentException("无效文件版本");
        if(versions!=null) {
            try{return versions.read(artifact,requested);}
            catch(org.springframework.web.server.ResponseStatusException missing){
                if(missing.getStatusCode().value()!=404 || requested!=artifact.getVersion())throw missing;
            }
        }
        if(requested!=artifact.getVersion())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"该历史版本尚未保存");
        try(var lease=quota.storageWrite(workspaceFiles.spaceDirectory(),0)) {
            byte[] bytes=readArtifactBytes(artifact.getNodeId(),artifact.getFileName());
            if(!ArtifactVersionStore.hash(bytes).equals(artifact.getContentHash()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"文件已变化，请重新载入版本");
            return bytes;
        }
    }
    public List<java.util.Map<String,Object>> listVersions(Artifact artifact){return versions.list(artifact);}

    public List<Artifact> listArtifacts(String nodeId) {
        return artifactRepo.findByNodeId(nodeId);
    }

    public void deleteArtifact(String nodeId, String artifactId) {
        if (isVirtualArtifactId(artifactId)) {
            String fileName = fileNameFromVirtualArtifactId(artifactId);
            Path filePath = resolveWorkspaceFile(nodeId, fileName);
            try { Files.deleteIfExists(filePath); } catch (IOException ignored) {}
            return;
        }

        artifactRepo.findById(artifactId).ifPresent(artifact -> {
            if (artifact.getNodeId().equals(nodeId)) {
                Path filePath = resolveWorkspaceFile(nodeId, artifact.getFileName());
                try { Files.deleteIfExists(filePath); } catch (IOException ignored) {}
                artifactRepo.delete(artifact);
            }
        });
    }

    public List<Artifact> listArtifactsFromFilesystem(String nodeId) {
        Path workspaceDir = workspaceFiles.directory(nodeId);
        List<Artifact> artifacts = new ArrayList<>();
        if (!Files.exists(workspaceDir)) return artifacts;

        try (var stream = Files.walk(workspaceDir)) {
            stream.filter(Files::isRegularFile)
                  .filter(p -> isVisibleWorkspaceFile(workspaceDir, p))
                  .forEach(filePath -> {
                      try {
                          String fileName = workspaceDir.relativize(filePath).toString()
                              .replace(java.io.File.separatorChar, '/');
                          LocalDateTime mtime = Files.getLastModifiedTime(filePath)
                              .toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime();

                          Artifact artifact = new Artifact();
                          artifact.setId(toVirtualArtifactId(fileName));
                          artifact.setNodeId(nodeId);
                          artifact.setFileName(fileName);
                          artifact.setFileType(detectFileType(fileName));
                          artifact.setSourceNodeId(nodeId);
                          artifact.setContentHash(sha256(Files.readAllBytes(filePath)));
                          artifact.setFileSize(Files.size(filePath));
                          artifact.setVersion(1);
                          artifact.setCreatedAt(mtime);
                          artifact.setUpdatedAt(mtime);
                          artifacts.add(artifact);
                      } catch (Exception ignored) {
                      }
                  });
        } catch (Exception ignored) {
        }
        return artifacts;
    }

    public void createWorkspaceDir(String nodeId) {
        try {
            Files.createDirectories(workspaceFiles.directory(nodeId));
        } catch (IOException e) {
            throw new RuntimeException("创建工作区目录失败: " + e.getMessage(), e);
        }
    }

    /** 删除节点的工作区：清空 artifact 记录并递归删除磁盘目录 */
    @Transactional
    public void deleteWorkspace(String nodeId) {
        artifactRepo.deleteByNodeId(nodeId);
        Path dir = workspaceFiles.ownedDirectory(nodeId);
        if (!Files.exists(dir)) return;
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder())
                 .forEach(p -> {
                     try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                 });
        } catch (IOException e) {
            // best-effort 清理，失败不阻断节点删除
        }
    }

    /**
     * 把磁盘上的文件同步到 artifact 表。
     * 既登记新文件（execute_command 创建的、或内存数据库重启后丢失记录但磁盘仍在的文件），
     * 也刷新已有 artifact 的大小和更新时间。跳过隐藏文件和 __pycache__ 等目录。
     */
    public void syncArtifactsFromFilesystem(String nodeId) {
        Path workspaceDir = workspaceFiles.directory(nodeId);
        if (!Files.exists(workspaceDir)) return;
        try (var stream = Files.walk(workspaceDir)) {
            stream.filter(Files::isRegularFile)
                  .filter(p -> isVisibleWorkspaceFile(workspaceDir, p))
                  .forEach(filePath -> {
                      String fileName = workspaceDir.relativize(filePath).toString()
                          .replace(java.io.File.separatorChar, '/');
                      try {
                          long size = Files.size(filePath);
                          String contentHash = sha256(Files.readAllBytes(filePath));
                          LocalDateTime mtime = Files.getLastModifiedTime(filePath)
                              .toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime();
                          Artifact existing = findArtifact(nodeId, fileName);
                          if (existing == null) {
                              Artifact a = new Artifact();
                              a.setId(UUID.randomUUID().toString());
                              a.setNodeId(nodeId);
                              a.setFileName(fileName);
                              a.setFileType(detectFileType(fileName));
                              a.setSourceNodeId(nodeId);
                              a.setContentHash(contentHash);
                              a.setFileSize(size);
                              a.setVersion(1);
                              a.setCreatedAt(mtime);
                              a.setUpdatedAt(mtime);
                              artifactRepo.save(a);
                          } else if (!contentHash.equals(existing.getContentHash()) ||
                                  existing.getFileSize() != size ||
                                  existing.getUpdatedAt() == null ||
                                  mtime.isAfter(existing.getUpdatedAt())) {
                              // 文件被 execute_command 等外部修改，刷新元数据
                              existing.setFileSize(size);
                              if (!contentHash.equals(existing.getContentHash())) {
                                  existing.setSourceContentHash(null);
                                  existing.setTransformSignature(null);
                              }
                              existing.setContentHash(contentHash);
                              existing.setUpdatedAt(mtime);
                              artifactRepo.save(existing);
                          }
                      } catch (Exception e) {
                          // ignore single file failure
                      }
                  });
        } catch (Exception e) {
            // ignore
        }
    }

    public String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + "KB";
        return (bytes / (1024 * 1024)) + "MB";
    }

    public String detectFileType(String fileName) {
        if (fileName == null) return "unknown";
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".py")) return "code-python";
        if (lower.endsWith(".js") || lower.endsWith(".ts") || lower.endsWith(".tsx") || lower.endsWith(".jsx")) return "code-javascript";
        if (lower.endsWith(".java")) return "code-java";
        if (lower.endsWith(".html") || lower.endsWith(".css")) return "code-web";
        if (lower.endsWith(".md")) return "document-md";
        if (lower.endsWith(".docx")) return "document-docx";
        if (lower.endsWith(".txt")) return "document-txt";
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".bmp")) return "image";
        if (lower.endsWith(".json")) return "config-json";
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "config-yaml";
        if (lower.endsWith(".sh")) return "script-shell";
        if (lower.endsWith(".c") || lower.endsWith(".cpp") || lower.endsWith(".h")) return "code-c";
        return "file";
    }

    public boolean isVirtualArtifactId(String artifactId) {
        return artifactId != null && artifactId.startsWith("file:");
    }

    public String fileNameFromVirtualArtifactId(String artifactId) {
        try {
            String encoded = artifactId.substring("file:".length());
            return new String(Base64.getUrlDecoder().decode(encoded), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException("非法虚拟文件 ID: " + artifactId);
        }
    }

    public String toVirtualArtifactId(String fileName) {
        String safeName = safeRelativeName(fileName);
        return "file:" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(safeName.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Validate and normalize a model-supplied workspace-relative artifact name. */
    public String normalizeArtifactName(String fileName) {
        return safeRelativeName(fileName);
    }

    private Path resolveWorkspaceFile(String nodeId, String fileName) {
        String safeName = safeRelativeName(fileName);
        Path workspaceDir = workspaceFiles.directory(nodeId).toAbsolutePath().normalize();
        Path filePath = workspaceDir.resolve(safeName).normalize();
        if (!filePath.startsWith(workspaceDir)) {
            throw new RuntimeException("非法文件路径: " + fileName);
        }
        workspaceFiles.rejectSymlinks(filePath);
        return filePath;
    }

    private Artifact findArtifact(String nodeId, String fileName) {
        List<Artifact> matches = artifactRepo.findAllByNodeIdAndFileName(nodeId, fileName);
        if (matches.isEmpty()) return null;
        Artifact keeper = matches.get(0);
        if (matches.size() > 1) {
            for (int i = 1; i < matches.size(); i++) {
                artifactRepo.delete(matches.get(i));
            }
        }
        return keeper;
    }

    private boolean isVisibleWorkspaceFile(Path workspaceDir, Path filePath) {
        if (Files.isSymbolicLink(filePath)) return false;
        Path relative = workspaceDir.relativize(filePath);
        for (Path part : relative) {
            String name = part.toString();
            if (name.startsWith(".") || "__pycache__".equals(name)) {
                return false;
            }
        }
        return !filePath.getFileName().toString().endsWith(".pyc");
    }

    private String safeRelativeName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new RuntimeException("文件名不能为空");
        }
        String normalizedInput = fileName.replace('\\', '/').trim();
        Path rawPath = Path.of(normalizedInput);
        if (rawPath.isAbsolute()) {
            throw new RuntimeException("非法文件名: " + fileName);
        }
        Path normalized = rawPath.normalize();
        String safe = normalized.toString().replace(java.io.File.separatorChar, '/');
        if (safe.isBlank() || ".".equals(safe) || safe.startsWith("../") || safe.contains("/../")) {
            throw new RuntimeException("非法文件名: " + fileName);
        }
        for (Path part : normalized) {
            String name = part.toString();
            if (name.isBlank() || ".".equals(name) || "..".equals(name) || name.startsWith(".")) {
                throw new RuntimeException("非法文件名: " + fileName);
            }
        }
        return safe;
    }

    private String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    private void pruneVersions(Path newestVersionPath) {
        int keep = Math.max(0, maxVersionsPerFile);
        Path parent = newestVersionPath.getParent();
        if (parent == null || !Files.exists(parent)) return;
        String prefix = newestVersionPath.getFileName().toString().replaceFirst("\\.v\\d+$", "") + ".v";
        try (var versions = Files.list(parent)) {
            List<Path> matches = versions
                .filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().startsWith(prefix))
                .sorted((left, right) -> Integer.compare(versionNumber(right), versionNumber(left)))
                .toList();
            for (int i = keep; i < matches.size(); i++) {
                Files.deleteIfExists(matches.get(i));
            }
        } catch (IOException ignored) {
            // Version pruning is best effort and must not block the current save.
        }
    }

    private int versionNumber(Path path) {
        String name = path.getFileName().toString();
        int marker = name.lastIndexOf(".v");
        if (marker < 0) return 0;
        try {
            return Integer.parseInt(name.substring(marker + 2));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
