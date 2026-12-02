package com.ainodes.modules.publication.application;

import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import jakarta.annotation.PreDestroy;
import java.util.Set;
import java.util.concurrent.*;
import org.slf4j.*;

@Component
public class PublicationScheduler {
    private static final Logger log = LoggerFactory.getLogger(PublicationScheduler.class);
    private final PublicationService publications;
    private final WorkspaceAccessService spaces;
    private final com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuReplyService replies;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final Set<String> recovered = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(100), r -> { Thread t = new Thread(r, "publication-scheduler"); t.setDaemon(true); return t; }, new ThreadPoolExecutor.AbortPolicy());
    public PublicationScheduler(PublicationService publications, WorkspaceAccessService spaces, com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuReplyService replies) { this.publications = publications; this.spaces = spaces; this.replies = replies; }
    @Scheduled(fixedDelay = 5000)
    public void tick() {
        for (String id : spaces.listActiveWorkspaceIds()) {
            if (!running.add(id)) continue;
            try { workers.execute(() -> {
                try { WorkspaceContext.run(id, () -> {
                    if (!recovered.contains(id)) { publications.recoverInterruptedPublications(); replies.recoverInterruptedReplies(); recovered.add(id); }
                    publications.publishDue();
                }); } catch (Exception e) { log.warn("工作空间 {} 定时发布处理失败: {}", id, e.getMessage()); }
                finally { running.remove(id); }
            }); } catch (RejectedExecutionException e) { running.remove(id); }
        }
    }
    @PreDestroy public void stop() { workers.shutdownNow(); }
}
