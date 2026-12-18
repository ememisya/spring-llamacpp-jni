package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.config.ChatTurnProperties;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.context.annotation.SessionScope;
import org.springframework.web.server.ResponseStatusException;

/** Shares native workers and the memory limit across all browser sessions. */
@Service
@EnableConfigurationProperties(ChatTurnProperties.class)
public class ChatTurnWorkers {

    /** Remains stable across sessions and changes when the application restarts. */
    final UUID serverId = UUID.randomUUID();

    /** Serializes chat, summary and encoder requests. */
    final ExecutorService inference = Executors.newSingleThreadExecutor();

    /** Runs independent speech clips, including nested stream jobs. */
    final ExecutorService speech;

    /** Keeps cleanup independent of long-running inference. */
    private final ScheduledExecutorService cleanup = Executors.newSingleThreadScheduledExecutor();

    /** Sessions whose turn caches need periodic expiry or shutdown. */
    private final Set<ChatTurnService> sessions = ConcurrentHashMap.newKeySet();

    /** One permit per retained turn, including unfinished work. */
    private final Semaphore capacity;

    /** Deployment limits for all session caches. */
    private final ChatTurnProperties properties;

    /** Time source shared by requests and expiry scans. */
    private final Clock clock;

    /**
     * Starts the application-wide workers.
     *
     * @param properties turn limits and cleanup schedule
     */
    @Autowired
    public ChatTurnWorkers(final ChatTurnProperties properties) {
        this(properties, Clock.systemUTC());
    }

    /**
     * Schedules a single cleanup scan for all sessions.
     *
     * @param properties turn limits and cleanup schedule
     * @param clock time source for idle retention
     */
    ChatTurnWorkers(final ChatTurnProperties properties, final Clock clock) {
        this.properties = properties;
        this.clock = clock;
        capacity = new Semaphore(properties.maxTurns());
        speech = new ThreadPoolExecutor(properties.speechWorkerCount(), Integer.MAX_VALUE,
                60, TimeUnit.SECONDS, new SynchronousQueue<>());
        final long interval = properties.cleanupInterval().toNanos();
        cleanup.scheduleWithFixedDelay(this::expire, interval, interval, TimeUnit.NANOSECONDS);
    }

    /**
     * Binds one cache to the HTTP session, including concurrent requests from other tabs.
     *
     * @return the session's turn service
     */
    @Bean
    @SessionScope
    public synchronized ChatTurnService chatTurnService() {
        if (cleanup.isShutdown()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chat workers are shutting down");
        }
        final ChatTurnService session = new ChatTurnService(this, clock, properties.retention());
        sessions.add(session);
        return session;
    }

    /**
     * Stops tracking a cache when its HTTP session ends.
     *
     * @param session retired turn cache
     */
    void unregister(final ChatTurnService session) {
        sessions.remove(session);
    }

    /** Reserves a turn without racing other sessions for the last slot. */
    void reserveTurn() {
        if (!capacity.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many active chat turns");
        }
    }

    /** Returns the slot when a turn leaves its owning session. */
    void releaseTurn() {
        capacity.release();
    }

    /** Reclaims idle results even when the browser stops making requests. */
    private void expire() {
        final Instant cutoff = clock.instant().minus(properties.retention());
        sessions.forEach(session -> session.expire(cutoff));
    }

    /** Wakes waiting requests before terminating the shared pools. */
    @PreDestroy
    public synchronized void shutdown() {
        cleanup.shutdownNow();
        sessions.forEach(ChatTurnService::shutdown);
        inference.shutdownNow();
        speech.shutdownNow();
    }
}
