package com.ainodes.platform.failure;

final class FailureRootCause {

    private FailureRootCause() {}

    static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        int guard = 0;
        while (cur.getCause() != null && cur.getCause() != cur && guard++ < 20) {
            cur = cur.getCause();
        }
        return cur;
    }
}
