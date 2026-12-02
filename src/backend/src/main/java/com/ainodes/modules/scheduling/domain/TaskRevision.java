package com.ainodes.modules.scheduling.domain;
import jakarta.persistence.*;
import java.time.LocalDateTime;
@Entity @Table(name="task_revisions")
public class TaskRevision extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    private String taskId;
    private int revision;
    private String actorAccountId;
    @Column(columnDefinition="text") private String contractJson;
    @Column(columnDefinition="text") private String changeReason;
    private LocalDateTime createdAt=LocalDateTime.now();
    public String getId(){return id;} public void setId(String v){id=v;}
    public String getTaskId(){return taskId;} public void setTaskId(String v){taskId=v;}
    public int getRevision(){return revision;} public void setRevision(int v){revision=v;}
    public String getActorAccountId(){return actorAccountId;} public void setActorAccountId(String v){actorAccountId=v;}
    public String getContractJson(){return contractJson;} public void setContractJson(String v){contractJson=v;}
    public String getChangeReason(){return changeReason;} public void setChangeReason(String v){changeReason=v;}
    public LocalDateTime getCreatedAt(){return createdAt;}
}
