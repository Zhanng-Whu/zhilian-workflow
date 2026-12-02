package com.ainodes.platform.realtime;

import com.ainodes.modules.identity.application.AuthService;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import org.springframework.messaging.*;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.support.*;
import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.Set;

@Component
public class WorkspaceStompAuthorization implements ChannelInterceptor {
    private final java.util.concurrent.ConcurrentHashMap<String, Map<String,Object>> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    private final AuthService auth;
    private final WorkspaceAccessService spaces;
    public WorkspaceStompAuthorization(AuthService auth, WorkspaceAccessService spaces) {
        this.auth = auth; this.spaces = spaces;
    }
    @Override public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (headers == null || headers.getCommand() == null) return message;
        StompCommand command = headers.getCommand();
        if (command == StompCommand.DISCONNECT) { sessions.remove(headers.getSessionId()); return message; }
        Map<String, Object> session = headers.getSessionAttributes();
        if (session == null) throw new MessageDeliveryException("Missing authenticated session");
        if (command == StompCommand.CONNECT) {
            String authorization = headers.getFirstNativeHeader("Authorization");
            String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : "";
            String workspace = headers.getFirstNativeHeader("X-Workspace-Id");
            var account = auth.authenticateToken(token).orElseThrow(() -> new MessageDeliveryException("Unauthorized"));
            spaces.requireMember(workspace, account.getId());
            session.put("workspaceId", workspace); session.put("authToken", token); session.put("accountId", account.getId());
            sessions.put(headers.getSessionId(), session);
            headers.setUser(() -> account.getId());
        } else {
            validateSession(session);
            if (command == StompCommand.SUBSCRIBE) {
                String prefix = "/topic/workspaces/" + session.get("workspaceId") + "/";
                String destination = headers.getDestination();
                if (destination == null || !destination.startsWith(prefix)
                        || destination.contains("*") || destination.contains(".."))
                    throw new MessageDeliveryException("Subscription denied");
            } else if (!Set.of(StompCommand.UNSUBSCRIBE, StompCommand.ACK, StompCommand.NACK).contains(command)) {
                // Client publication to broker topics and arbitrary application messages is forbidden.
                throw new MessageDeliveryException("Client publication denied");
            }
        }
        return message;
    }
    public boolean mayDeliver(Message<?> message) {
        var headers = org.springframework.messaging.simp.SimpMessageHeaderAccessor.wrap(message);
        var session = sessions.get(headers.getSessionId());
        if (session == null) return false;
        try {
            validateSession(session);
            String destination = headers.getDestination();
            return destination != null && destination.startsWith("/topic/workspaces/" + session.get("workspaceId") + "/");
        } catch (RuntimeException e) { return false; }
    }
    @org.springframework.context.event.EventListener
    public void disconnected(org.springframework.web.socket.messaging.SessionDisconnectEvent event) {
        sessions.remove(event.getSessionId());
    }
    private void validateSession(Map<String, Object> session) {
        var account = auth.authenticateToken((String) session.get("authToken"))
            .orElseThrow(() -> new MessageDeliveryException("Session revoked"));
        spaces.requireMember((String) session.get("workspaceId"), account.getId());
    }
}
