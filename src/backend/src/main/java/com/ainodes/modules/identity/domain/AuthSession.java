package com.ainodes.modules.identity.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "auth_sessions")
public class AuthSession {

    @Id
    private String id;

    @Column(nullable = false)
    private String accountId;

    @Column(nullable = false, unique = true, length = 128)
    private String tokenHash;

    private LocalDateTime expiresAt;

    private LocalDateTime createdAt;

    private LocalDateTime lastSeenAt;

    private boolean revoked = false;
    @Column(length = 200) private String deviceName;
    @Column(length = 512) private String userAgent;
    @Column(length = 100) private String remoteAddress;
    private LocalDateTime reauthenticatedAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (lastSeenAt == null) lastSeenAt = createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getAccountId() { return accountId; }
    public void setAccountId(String accountId) { this.accountId = accountId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(LocalDateTime lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }
    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String value) { deviceName = value; }
    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String value) { userAgent = value; }
    public String getRemoteAddress() { return remoteAddress; }
    public void setRemoteAddress(String value) { remoteAddress = value; }
    public LocalDateTime getReauthenticatedAt() { return reauthenticatedAt; }
    public void setReauthenticatedAt(LocalDateTime value) { reauthenticatedAt = value; }
}
