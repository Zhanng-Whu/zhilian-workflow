package com.ainodes.modules.scheduling.domain;

public enum TaskStatus {
    CREATED,
    IN_PROGRESS,
    WAITING_NODE,
    WAITING_HUMAN,
    REVIEWING,
    DONE,
    FAILED,
    CANCELLED;

    public boolean isTerminal() { return this == DONE || this == FAILED || this == CANCELLED; }
}
