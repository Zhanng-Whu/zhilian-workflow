package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.collaboration.application.MessageCreatedHandler;
import org.springframework.stereotype.Component;

@Component
public class SchedulingMessageCreatedHandler implements MessageCreatedHandler {
    private final NodeRepository nodes;
    private final ExecutionOutboxService outbox;
    private final MemoryRuntimeService memory;
    private final TaskWaitService taskWaits;

    public SchedulingMessageCreatedHandler(NodeRepository nodes,
                                           ExecutionOutboxService outbox,
                                           MemoryRuntimeService memory,
                                           TaskWaitService taskWaits) {
        this.nodes = nodes;
        this.outbox = outbox;
        this.memory = memory;
        this.taskWaits = taskWaits;
    }

    @Override
    public void afterMessageCreated(Message message, boolean enqueueTarget) {
        memory.recordOutgoingMessage(message);
        if (!enqueueTarget) return;
        nodes.findById(message.getToNodeId())
            .filter(node -> node.getType() == NodeType.AI)
            .ifPresent(node -> {
                // A parent explicitly waiting for ALL_COMPLETED is a barrier: intermediate
                // result submissions remain persisted, but only the final matching event wakes it.
                if (!taskWaits.shouldEnqueue(message)) return;
                outbox.enqueue(node.getId(), message.getId(), false);
            });
    }
}
