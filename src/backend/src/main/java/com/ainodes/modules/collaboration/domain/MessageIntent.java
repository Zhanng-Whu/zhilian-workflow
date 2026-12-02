package com.ainodes.modules.collaboration.domain;

/** Business intent is independent from the UI message type and drives wake-up policy. */
public enum MessageIntent {
    LEGACY_CHAT,
    TASK_ASSIGNMENT,
    QUESTION,
    QUESTION_ANSWER,
    PROGRESS_UPDATE,
    BLOCKER,
    RESULT_SUBMISSION,
    RESULT_REVIEW,
    HUMAN_REPORT,
    PERMISSION_REQUEST,
    PERMISSION_RESULT,
    HUMAN_INPUT_REQUEST,
    HUMAN_INPUT_RESPONSE,
    HUMAN_ACTION_REQUEST,
    HUMAN_ACTION_RESULT,
    APPROVAL_SUBMISSION,
    APPROVAL_RESULT,
    WAIT_DEADLINE,
    SYSTEM_ERROR,
    TASK_REVISION,
    TASK_DISCUSSION
}
