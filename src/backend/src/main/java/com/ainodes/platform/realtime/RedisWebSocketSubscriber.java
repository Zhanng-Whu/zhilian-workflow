package com.ainodes.platform.realtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
public class RedisWebSocketSubscriber implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(RedisWebSocketSubscriber.class);
    private final SimpMessagingTemplate messaging;
    private final ObjectMapper objectMapper;

    public RedisWebSocketSubscriber(SimpMessagingTemplate messaging, ObjectMapper objectMapper) {
        this.messaging = messaging;
        this.objectMapper = objectMapper;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            Map<String, Object> envelope = objectMapper.readValue(
                new String(message.getBody(), StandardCharsets.UTF_8), new TypeReference<>() {});
            String destination = String.valueOf(envelope.get("destination"));
            messaging.convertAndSend(destination, envelope.get("payload"));
        } catch (Exception e) {
            log.warn("Redis WebSocket 事件无法送达: {}", e.getClass().getSimpleName());
        }
    }
}
