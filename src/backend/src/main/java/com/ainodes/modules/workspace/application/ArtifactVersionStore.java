package com.ainodes.modules.workspace.application;

import com.ainodes.modules.workspace.domain.Artifact;
import com.ainodes.platform.tenancy.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.nio.file.*;
import java.util.*;

@Service
public class ArtifactVersionStore {
    private final JdbcTemplate jdbc; private final WorkspaceFiles files;
    public ArtifactVersionStore(JdbcTemplate jdbc,WorkspaceFiles files){this.jdbc=jdbc;this.files=files;}
    public void capture(Artifact artifact,byte[] bytes) {
        String hash=hash(bytes);
        if(!hash.equals(artifact.getContentHash()))throw new IllegalStateException("文件内容与版本记录不一致");
        Path path=path(artifact.getNodeId(),artifact.getId(),artifact.getVersion(),hash);
        try {
            Files.createDirectories(path.getParent());
            try { Files.write(path,bytes,StandardOpenOption.CREATE_NEW); }
            catch(FileAlreadyExistsException existing) { if(!hash(Files.readAllBytes(path)).equals(hash))throw new IllegalStateException("不可变文件版本校验失败"); }
        }catch(java.io.IOException e){throw new IllegalStateException("保存文件历史版本失败",e);}
        jdbc.update("INSERT INTO artifact_versions(artifact_id,version,workspace_id,node_id,task_id,instruction_revision,content_hash,file_size) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(artifact_id,version) DO NOTHING",
            artifact.getId(),artifact.getVersion(),WorkspaceContext.requireWorkspaceId(),artifact.getNodeId(),artifact.getTaskId(),artifact.getInstructionRevision(),hash,bytes.length);
        // A retry must agree with the immutable receipt, never overwrite it.
        var rows=jdbc.queryForList("SELECT content_hash FROM artifact_versions WHERE artifact_id=? AND version=? AND workspace_id=?",artifact.getId(),artifact.getVersion(),WorkspaceContext.requireWorkspaceId());
        if(rows.size()!=1 || !hash.equals(rows.get(0).get("content_hash")))throw new IllegalStateException("文件版本已存在不同内容");
    }
    public byte[] read(Artifact artifact,int version) {
        files.directory(artifact.getNodeId());
        var rows=jdbc.queryForList("SELECT content_hash FROM artifact_versions WHERE artifact_id=? AND version=? AND node_id=? AND workspace_id=?",
            artifact.getId(),version,artifact.getNodeId(),WorkspaceContext.requireWorkspaceId());
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"该历史版本尚未保存或已删除");
        String hash=String.valueOf(rows.get(0).get("content_hash"));
        try { byte[] bytes=Files.readAllBytes(path(artifact.getNodeId(),artifact.getId(),version,hash));
            if(!hash(bytes).equals(hash))throw new ResponseStatusException(HttpStatus.CONFLICT,"文件版本校验失败");return bytes;
        }catch(java.io.IOException e){throw new ResponseStatusException(HttpStatus.NOT_FOUND,"文件版本不可用",e);}
    }
    public List<Map<String,Object>> list(Artifact a) {
        return jdbc.queryForList("SELECT version,content_hash,file_size,task_id,instruction_revision,created_at FROM artifact_versions WHERE artifact_id=? AND node_id=? AND workspace_id=? ORDER BY version DESC",
            a.getId(),a.getNodeId(),WorkspaceContext.requireWorkspaceId());
    }
    private Path path(String node,String id,int version,String hash) {
        if(!id.matches("[A-Za-z0-9_-]{1,100}") || version<1 || !hash.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("无效文件版本");
        Path path=files.directory(node).resolve(".artifact-versions").resolve(id).resolve(version+"-"+hash);
        files.rejectSymlinks(path);return path;
    }
    public static String hash(byte[] bytes) {
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
