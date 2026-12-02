package com.ainodes.platform.tenancy;

import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.nio.file.*;

/** Node file workbenches are distinct from product team workspaces. */
@Component
public class WorkspaceFiles {
    private final NodeRepository nodes;
    private final Path root;
    public WorkspaceFiles(NodeRepository nodes, @Value("${workspace.root-path:./workspaces}") String root) {
        this.nodes = nodes; this.root = Path.of(root).toAbsolutePath().normalize();
    }
    public Path directory(String nodeId) {
        ExecutionFence.check();
        if (!nodes.existsById(nodeId)) throw new SecurityException("节点不存在或无权访问");
        return ownedDirectory(nodeId);
    }
    /** Only for post-deletion cleanup after scoped node lookup has succeeded. */
    public Path ownedDirectory(String nodeId) {
        if (nodeId == null || !nodeId.matches("[A-Za-z0-9_-]{1,100}")) throw new SecurityException("无效节点标识");
        String space = WorkspaceContext.requireWorkspaceId();
        // Preserve historical locations without moving/deleting files during database migration.
        Path directory = "legacy-unassigned".equals(space) ? root.resolve(nodeId) : root.resolve(space).resolve(nodeId);
        rejectSymlinks(directory);
        return directory;
    }
    public Path spaceDirectory() {
        String space = WorkspaceContext.requireWorkspaceId();
        return "legacy-unassigned".equals(space) ? root : root.resolve(space);
    }
    public String volumeSubpath(String nodeId) { return root.relativize(ownedDirectory(nodeId)).toString(); }
    public void rejectSymlinks(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(root)) throw new SecurityException("文件路径越界");
        for (Path cursor = normalized; cursor != null && cursor.startsWith(root); cursor = cursor.getParent()) {
            if (Files.isSymbolicLink(cursor)) throw new SecurityException("不允许通过符号链接访问节点文件");
        }
    }
}
