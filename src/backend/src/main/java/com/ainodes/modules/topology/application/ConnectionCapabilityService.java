package com.ainodes.modules.topology.application;

import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeStatus;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.domain.IntegrationProvider;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Resolves the effective communication boundary for one node.
 * Same-department peers are reachable without an edge; cross-department peers
 * require an explicit edge in the topology. This is an authorization snapshot,
 * not a hint that the model may override.
 */
@Service
public class ConnectionCapabilityService {

    public enum Capability {
        TASK_SEND,
        INFO_SEND,
        PERMISSION_ASK,
        APPROVAL_SUBMIT,
        HELP_REQUEST,
        XIAOHONGSHU_READ,
        XIAOHONGSHU_STAGE
    }

    public record ReachableNode(String id, String name, NodeType type, NodeStatus status,
                                IntegrationProvider integrationProvider, String relation) {
        public boolean isAi() { return type == NodeType.AI; }
        public boolean isHuman() { return type == NodeType.HUMAN; }
        public boolean isIntegration() { return type == NodeType.INTEGRATION; }
        public boolean isActor() { return isAi() || isHuman(); }
    }

    public record Snapshot(String nodeId, String topologyVersion,
                           List<ReachableNode> reachableNodes,
                           Set<Capability> capabilities) {
        public Snapshot {
            reachableNodes = List.copyOf(reachableNodes);
            capabilities = Set.copyOf(capabilities);
        }

        public boolean canReach(String targetNodeId) {
            return reachableNodes.stream().anyMatch(node -> node.id().equals(targetNodeId));
        }

        public ReachableNode find(String targetNodeId) {
            return reachableNodes.stream()
                .filter(node -> node.id().equals(targetNodeId))
                .findFirst().orElse(null);
        }

        public boolean has(Capability capability) { return capabilities.contains(capability); }

        public List<ReachableNode> aiNodes() {
            return reachableNodes.stream().filter(ReachableNode::isAi).toList();
        }

        public List<ReachableNode> humanNodes() {
            return reachableNodes.stream().filter(ReachableNode::isHuman).toList();
        }

        public List<ReachableNode> xiaohongshuNodes() {
            return reachableNodes.stream()
                .filter(ReachableNode::isIntegration)
                .filter(node -> node.integrationProvider() == IntegrationProvider.XIAOHONGSHU)
                .toList();
        }
    }

    private final NodeRepository nodeRepo;
    private final EdgeRepository edgeRepo;

    public ConnectionCapabilityService(NodeRepository nodeRepo, EdgeRepository edgeRepo) {
        this.nodeRepo = nodeRepo;
        this.edgeRepo = edgeRepo;
    }

    public Snapshot resolve(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("节点 ID 不能为空");
        }
        Node current = nodeRepo.findById(nodeId)
            .orElseThrow(() -> new IllegalArgumentException("节点不存在: " + nodeId));
        List<Node> allNodes = nodeRepo.findAll();
        List<Edge> allEdges = edgeRepo.findAll();
        Set<String> explicitNeighbors = allEdges.stream()
            .filter(Objects::nonNull)
            .filter(edge -> nodeId.equals(edge.getSourceNodeId()) || nodeId.equals(edge.getTargetNodeId()))
            .map(edge -> nodeId.equals(edge.getSourceNodeId()) ? edge.getTargetNodeId() : edge.getSourceNodeId())
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

        List<ReachableNode> reachable = new ArrayList<>();
        for (Node candidate : allNodes) {
            if (candidate == null || candidate.getId() == null || candidate.getId().equals(nodeId)) continue;
            // Department membership grants actor-to-actor communication only. External
            // integrations always require a direct edge because they can cause side effects.
            boolean sameDepartment = current.getType() != NodeType.INTEGRATION
                && candidate.getType() != NodeType.INTEGRATION
                && sameDepartment(current, candidate);
            boolean explicitEdge = explicitNeighbors.contains(candidate.getId());
            if (!sameDepartment && !explicitEdge) continue;
            reachable.add(new ReachableNode(candidate.getId(), candidate.getName(), candidate.getType(),
                candidate.getStatus(), candidate.getIntegrationProvider(),
                sameDepartment ? "SAME_DEPARTMENT" : "EXPLICIT_EDGE"));
        }
        reachable.sort(Comparator.comparing(ReachableNode::name,
                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
            .thenComparing(ReachableNode::id, Comparator.nullsLast(Comparator.naturalOrder())));

        Set<NodeType> reachableTypes = reachable.stream().map(ReachableNode::type)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        EnumSet<Capability> capabilities = EnumSet.noneOf(Capability.class);
        if (reachableTypes.contains(NodeType.AI)) {
            capabilities.add(Capability.TASK_SEND);
            capabilities.add(Capability.INFO_SEND);
        }
        if (reachableTypes.contains(NodeType.HUMAN)) {
            capabilities.add(Capability.INFO_SEND);
            capabilities.add(Capability.PERMISSION_ASK);
            capabilities.add(Capability.APPROVAL_SUBMIT);
        }
        if (reachable.stream().anyMatch(ReachableNode::isActor)) capabilities.add(Capability.HELP_REQUEST);
        if (!reachable.stream()
                .filter(ReachableNode::isIntegration)
                .filter(node -> node.integrationProvider() == IntegrationProvider.XIAOHONGSHU)
                .toList().isEmpty()) {
            capabilities.add(Capability.XIAOHONGSHU_READ);
            capabilities.add(Capability.XIAOHONGSHU_STAGE);
        }

        return new Snapshot(nodeId, version(current, allNodes, allEdges), reachable, capabilities);
    }

    public boolean canCommunicate(String fromNodeId, String targetNodeId) {
        ReachableNode target = resolve(fromNodeId).find(targetNodeId);
        return target != null && target.isActor();
    }

    public boolean canUse(Snapshot snapshot, String targetNodeId, Capability capability) {
        if (!canUseSnapshot(snapshot, targetNodeId, capability)) return false;
        try {
            // The model receives a stable per-run snapshot, but authorization is
            // checked against the live topology again at the moment of sending.
            return canUseSnapshot(resolve(snapshot.nodeId()), targetNodeId, capability);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean canUseSnapshot(Snapshot snapshot, String targetNodeId, Capability capability) {
        if (snapshot == null || targetNodeId == null || targetNodeId.isBlank() || capability == null) return false;
        ReachableNode target = snapshot.find(targetNodeId);
        if (target == null || !snapshot.has(capability)) return false;
        return switch (capability) {
            case TASK_SEND -> target.isAi();
            case INFO_SEND -> target.isActor();
            case PERMISSION_ASK, APPROVAL_SUBMIT -> target.isHuman();
            case HELP_REQUEST -> target.isActor();
            case XIAOHONGSHU_READ, XIAOHONGSHU_STAGE -> target.isIntegration()
                && target.integrationProvider() == IntegrationProvider.XIAOHONGSHU;
        };
    }

    private boolean sameDepartment(Node a, Node b) {
        return a != null && b != null
            && a.getDepartmentId() != null && !a.getDepartmentId().isBlank()
            && a.getDepartmentId().equals(b.getDepartmentId());
    }

    private String version(Node current, List<Node> nodes, List<Edge> edges) {
        String seed = current.getId() + "|" + nodes.stream()
            .filter(Objects::nonNull)
            .sorted(Comparator.comparing(Node::getId, Comparator.nullsLast(Comparator.naturalOrder())))
            .map(node -> String.join("|", Objects.toString(node.getId(), ""),
                Objects.toString(node.getDepartmentId(), ""), Objects.toString(node.getType(), ""),
                Objects.toString(node.getIntegrationProvider(), "")))
            .collect(Collectors.joining(";")) + "|" + edges.stream()
            .filter(Objects::nonNull)
            .sorted(Comparator.comparing(Edge::getId, Comparator.nullsLast(Comparator.naturalOrder())))
            .map(edge -> Objects.toString(edge.getId(), "") + ":"
                + Objects.toString(edge.getSourceNodeId(), "") + ":"
                + Objects.toString(edge.getTargetNodeId(), ""))
            .collect(Collectors.joining(";"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(seed.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (Exception e) {
            return Integer.toHexString(seed.hashCode()).toLowerCase(Locale.ROOT);
        }
    }
}
