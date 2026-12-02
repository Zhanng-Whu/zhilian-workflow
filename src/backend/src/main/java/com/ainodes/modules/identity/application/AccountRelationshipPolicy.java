package com.ainodes.modules.identity.application;

/** Personal/social module implements this without granting any organization permission. */
public interface AccountRelationshipPolicy {
    boolean isBlocked(String accountId, String otherAccountId);
}
