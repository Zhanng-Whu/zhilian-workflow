package com.ainodes.modules.scheduling.engine;

/** Scheduling port implemented by the AI agent module. */
public interface NodeExecutionHandler {
    void execute(String nodeId, String triggerMessageId);
}
