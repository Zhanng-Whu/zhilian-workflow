package com.ainodes.modules.topology.api;

import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.domain.EdgeBlock;
import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeBlockRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.collaboration.application.MessageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/edges")
public class EdgeController {

    @Autowired private com.ainodes.modules.canvas.application.BoardService boards;
    @Autowired private EdgeRepository edgeRepo;
    @Autowired private EdgeBlockRepository edgeBlockRepo;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private MessageService messageService;

    @GetMapping
    public List<Edge> getAllEdges() {
        return edgeRepo.findAll();
    }

    @PostMapping
    public ResponseEntity<?> createEdge(@RequestBody Map<String,String> body, @RequestHeader(value="If-Match",required=false) String revision) {
        return versioned(boards.mutate(revision, () -> createEdgeInternal(body)));
    }
    private ResponseEntity<?> createEdgeInternal(Map<String,String> body) {
        String sourceNodeId = body.get("sourceNodeId");
        String targetNodeId = body.get("targetNodeId");

        if (sourceNodeId == null || sourceNodeId.isBlank()
                || targetNodeId == null || targetNodeId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "sourceNodeId 和 targetNodeId 不能为空"));
        }
        if (sourceNodeId.equals(targetNodeId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "不能创建节点到自身的连线"));
        }
        if (!nodeRepo.existsById(sourceNodeId) || !nodeRepo.existsById(targetNodeId)) {
            return ResponseEntity.badRequest().body(Map.of("error", "节点不存在"));
        }

        // Edges are undirected communication links; either stored orientation is equivalent.
        List<Edge> existing = edgeRepo.findBetweenNodes(sourceNodeId, targetNodeId);
        if (!existing.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "连线已存在"));
        }

        Edge edge = new Edge();
        edge.setId(UUID.randomUUID().toString());
        edge.setSourceNodeId(sourceNodeId);
        edge.setTargetNodeId(targetNodeId);
        edge.setCreatedAt(LocalDateTime.now());
        unblockPair(sourceNodeId, targetNodeId);
        Edge saved = edgeRepo.save(edge);
        boards.setEdgeHandles(saved.getId(),body.get("sourceHandle"),body.get("targetHandle"));
        return ResponseEntity.ok(saved);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteEdge(@PathVariable String id, @RequestHeader(value="If-Match",required=false) String revision) {
        return versioned(boards.mutate(revision, () -> deleteEdgeInternal(id)));
    }
    private ResponseEntity<?> deleteEdgeInternal(String id) {
        Edge edge = edgeRepo.findById(id).orElse(null);
        if (edge == null) return ResponseEntity.notFound().build();
        blockPair(edge.getSourceNodeId(), edge.getTargetNodeId());
        edgeRepo.deleteById(id);
        return ResponseEntity.ok(Map.of("success", true));
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<?> getEdgeMessages(@PathVariable String id) {
        return edgeRepo.findById(id).map(edge -> {
            List<Message> messages = messageService.getEdgeMessages(
                edge.getSourceNodeId(), edge.getTargetNodeId());
            return ResponseEntity.ok(messages);
        }).orElse(ResponseEntity.notFound().build());
    }

    private void blockPair(String nodeA, String nodeB) {
        String[] pair = normalizedPair(nodeA, nodeB);
        if (edgeBlockRepo.findByNodeAIdAndNodeBId(pair[0], pair[1]).isPresent()) return;
        EdgeBlock block = new EdgeBlock();
        block.setId(UUID.randomUUID().toString());
        block.setNodeAId(pair[0]);
        block.setNodeBId(pair[1]);
        block.setCreatedAt(LocalDateTime.now());
        edgeBlockRepo.save(block);
    }

    private void unblockPair(String nodeA, String nodeB) {
        String[] pair = normalizedPair(nodeA, nodeB);
        edgeBlockRepo.deleteByNodeAIdAndNodeBId(pair[0], pair[1]);
    }

    private String[] normalizedPair(String nodeA, String nodeB) {
        if (nodeA.compareTo(nodeB) <= 0) return new String[]{nodeA, nodeB};
        return new String[]{nodeB, nodeA};
    }
    private ResponseEntity<?> versioned(ResponseEntity<?> response) {
        return response; // BoardService attached the exact revision before committing.
    }
}
