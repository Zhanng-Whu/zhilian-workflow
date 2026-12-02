package com.ainodes.modules.agent.application;

import com.ainodes.modules.scheduling.engine.NodeExecutionHandler;
import org.springframework.stereotype.Component;

@Component
public class AgentNodeExecutionHandler implements NodeExecutionHandler {
    private final AIService aiService;

    public AgentNodeExecutionHandler(AIService aiService) {
        this.aiService = aiService;
    }

    @Override
    public void execute(String nodeId, String triggerMessageId) {
        aiService.triggerNode(nodeId, triggerMessageId);
    }
}
