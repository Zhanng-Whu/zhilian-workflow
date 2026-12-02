package com.ainodes.modules.identity.domain;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDateTime;
@Entity
@Table(name="workspace_invitations")
public class WorkspaceInvitation {
    @Id private String id;
    @Column(nullable=false) private String workspaceId;
    @Column(nullable=false) private String inviterAccountId;
    @Column(nullable=false) private String targetAccountId;
    @Column(nullable=false,length=40) private String role;
    @JsonIgnore @Column(columnDefinition="text") private String capabilitiesJson;
    @Column(length=100) private String requestId;
    @Column(nullable=false,length=30) private String status="PENDING";
    @Column(nullable=false) private LocalDateTime createdAt;
    @Column(nullable=false) private LocalDateTime expiresAt;
    private LocalDateTime respondedAt;
    @PrePersist public void initialize() { if(createdAt==null) createdAt=LocalDateTime.now(); }
    public String getId(){return id;} public void setId(String v){id=v;}
    public String getWorkspaceId(){return workspaceId;} public void setWorkspaceId(String v){workspaceId=v;}
    public String getInviterAccountId(){return inviterAccountId;} public void setInviterAccountId(String v){inviterAccountId=v;}
    public String getTargetAccountId(){return targetAccountId;} public void setTargetAccountId(String v){targetAccountId=v;}
    public String getRole(){return role;} public void setRole(String v){role=v;}
    public String getCapabilitiesJson(){return capabilitiesJson;} public void setCapabilitiesJson(String v){capabilitiesJson=v;}
    public String getRequestId(){return requestId;} public void setRequestId(String v){requestId=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
    public LocalDateTime getExpiresAt(){return expiresAt;} public void setExpiresAt(LocalDateTime v){expiresAt=v;}
    public LocalDateTime getRespondedAt(){return respondedAt;} public void setRespondedAt(LocalDateTime v){respondedAt=v;}
}
