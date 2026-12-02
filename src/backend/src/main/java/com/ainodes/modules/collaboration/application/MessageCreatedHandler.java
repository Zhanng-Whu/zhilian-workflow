package com.ainodes.modules.collaboration.application;

import com.ainodes.modules.collaboration.domain.Message;

/** Extension point invoked inside the message transaction after persistence. */
public interface MessageCreatedHandler {
    void afterMessageCreated(Message message, boolean enqueueTarget);
}
