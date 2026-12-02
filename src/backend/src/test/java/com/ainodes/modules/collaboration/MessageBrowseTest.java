package com.ainodes.modules.collaboration;
import com.ainodes.modules.collaboration.application.MessageBrowseService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MessageBrowseTest {
    @Test void approvalCursorsBindAccountWorkspaceNodeAndInboxKind() throws Exception {
        var em=mock(EntityManager.class);var mapper=new ObjectMapper();var service=new MessageBrowseService(em,mapper);
        try(var scope=WorkspaceContext.open("space-a","user-a")) {
            for(var cursor:new MessageBrowseService.Cursor[]{
                new MessageBrowseService.Cursor(2,"space-b","user-a","human","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(2,"space-a","user-b","human","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(2,"space-a","user-a","other","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(1,"space-a","user-a","human","2026-09-16T00:00:00","id")}) {
                String token=Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(cursor));
                assertThrows(IllegalArgumentException.class,()->service.approvals(50,token,"human"));
            }
            assertThrows(IllegalArgumentException.class,()->service.approvals(101,null,"human"));
        }
        verifyNoInteractions(em);
    }
    @Test void invalidCursorNeverReachesTheDatabase() throws Exception {
        var em=mock(EntityManager.class);var mapper=new ObjectMapper();var service=new MessageBrowseService(em,mapper);
        try(var scope=WorkspaceContext.open("space-a","user-a")) {
            for(var cursor:new MessageBrowseService.Cursor[]{
                new MessageBrowseService.Cursor(1,"space-b","","","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(1,"space-a","different query","","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(1,"space-a","","different node","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(2,"space-a","","","2026-09-16T00:00:00","id"),
                new MessageBrowseService.Cursor(1,"space-a","","","invalid-date","id")}) {
                String token=Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(cursor));
                assertThrows(IllegalArgumentException.class,()->service.page(50,token,"",""));
            }
            assertThrows(IllegalArgumentException.class,()->service.page(50,"not valid base64!","",""));
        }
        verifyNoInteractions(em);
    }
    @Test void requestBoundsRejectUnboundedReadsBeforeDatabaseAccess() {
        var em=mock(EntityManager.class);var service=new MessageBrowseService(em,new ObjectMapper());
        try(var scope=WorkspaceContext.open("space-a","user-a")) {
            for(int limit:new int[]{-1,0,101,Integer.MAX_VALUE})assertThrows(IllegalArgumentException.class,()->service.page(limit,null,"",""));
            assertThrows(IllegalArgumentException.class,()->service.page(50,null,"x".repeat(201),""));
            assertThrows(IllegalArgumentException.class,()->service.page(50,"x".repeat(4097),"",""));
        }
        verifyNoInteractions(em);
    }
}
