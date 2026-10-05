package com.ememisya.llamacpp.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits and timing for resumable chat turns.
 *
 * @param maxTurns maximum number of turns retained in memory
 * @param retention idle time before a finished turn can expire
 * @param cleanupInterval interval between scans for expired turns
 * @param speechWorkerCount number of speech workers kept available between turns
 */
@ConfigurationProperties("chat-turn")
public record ChatTurnProperties(int maxTurns, Duration retention, Duration cleanupInterval, int speechWorkerCount) {

    /** Requires positive limits and durations so the turn cache and scheduler can run. */
    public ChatTurnProperties {
        if (maxTurns <= 0) {
            throw new IllegalArgumentException("chat-turn.max-turns must be positive");
        }
        if (retention == null || retention.isZero() || retention.isNegative()) {
            throw new IllegalArgumentException("chat-turn.retention must be a positive duration");
        }
        if (cleanupInterval == null || cleanupInterval.isZero() || cleanupInterval.isNegative()) {
            throw new IllegalArgumentException("chat-turn.cleanup-interval must be a positive duration");
        }
        if (speechWorkerCount <= 0) {
            throw new IllegalArgumentException("chat-turn.speech-worker-count must be positive");
        }
    }
}
