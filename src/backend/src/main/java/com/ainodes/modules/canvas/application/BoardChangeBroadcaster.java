package com.ainodes.modules.canvas.application;

import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.platform.realtime.WebSocketService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Also observes committed AI/worker/database changes, without loading another workspace in a transaction. */
@Component
public class BoardChangeBroadcaster {
    private static final Logger log=LoggerFactory.getLogger(BoardChangeBroadcaster.class);
    private final WorkspaceAccessService access;
    private final BoardService boards;
    private final WebSocketService realtime;
    private final Map<String,Long> delivered=new ConcurrentHashMap<>();
    public BoardChangeBroadcaster(WorkspaceAccessService access,BoardService boards,WebSocketService realtime) { this.access=access;this.boards=boards;this.realtime=realtime; }
    @Scheduled(fixedDelayString="${board.revision-poll-ms:1000}")
    public void publishCommittedChanges() {
        var ids=access.listActiveWorkspaceIds();
        delivered.keySet().retainAll(ids);
        for(String id:ids) {
            try(var ignored=WorkspaceContext.open(id,null)) {
                long revision=boards.currentRevision();
                Long old=delivered.put(id,revision);
                if(old==null || old!=revision) realtime.pushWorkspaceEvent("board",Map.of("revision",revision));
            } catch(Exception error) { log.warn("Could not publish board revision for {}: {}",id,error.getClass().getSimpleName()); }
        }
    }
}
