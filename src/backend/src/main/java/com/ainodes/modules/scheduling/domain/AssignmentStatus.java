package com.ainodes.modules.scheduling.domain;

public enum AssignmentStatus {
    PENDING,
    RUNNING,
    WAITING_DEPENDENCY,
    WAITING_HUMAN,
    SUBMITTED,
    COMPLETED,
    REWORK,
    FAILED,
    CANCELLED,
    SUPERSEDED
}
