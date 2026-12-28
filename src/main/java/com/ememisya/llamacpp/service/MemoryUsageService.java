package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.model.MemoryUsage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Publishes resident-memory readings without blocking generation on browser I/O. */
@Service
@Scope(value = "workspace", proxyMode = ScopedProxyMode.TARGET_CLASS)
public class MemoryUsageService {

    /** Open browser subscriptions and their servlet completion signals. */
    private final Map<SseEmitter, CompletableFuture<Void>> subscribers = new ConcurrentHashMap<>();

    /** Preserves the order of readings sent to each browser. */
    private final ExecutorService publisher;

    /** Reads the current process's resident memory. */
    private final LongSupplier residentMemory;

    /** Last resident size of this session's worker. */
    private volatile long workerBytes = -1;

    /**
     * Deliver native updates without using the servlet proxy on the worker reader thread.
     * @return a callback bound to this session
     */
    public LongConsumer listener() {
        return bytes -> {
            workerBytes = bytes;
            publish();
        };
    }

    /** Creates a session publisher to receive readings from its worker. */
    public MemoryUsageService() {
        residentMemory = null;
        publisher = Executors.newSingleThreadExecutor();
    }

    /**
     * Configures the sampling source and the ordered event publisher.
     *
     * @param residentMemory process memory reader
     * @param publisher ordered executor owned by this service
     */
    MemoryUsageService(final LongSupplier residentMemory, final ExecutorService publisher) {
        this.residentMemory = residentMemory;
        this.publisher = publisher;
    }

    /** Installs the observer for the life of the application. */
    @PostConstruct
    public void start() {
        if (residentMemory != null) {
            LlamaCpp.setMemoryListener(this::publish);
        }
    }

    /**
     * Registers a listener and queues its initial reading.
     *
     * @return the open stream, including a reading taken on subscription
     */
    public synchronized SseEmitter subscribe() {
        if (publisher.isShutdown()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Memory publisher is shutting down");
        }
        final SseEmitter emitter = new SseEmitter(0L);
        final CompletableFuture<Void> completed = new CompletableFuture<>();
        emitter.onCompletion(() -> {
            subscribers.remove(emitter);
            completed.complete(null);
        });
        emitter.onError(error -> subscribers.remove(emitter));
        final MemoryUsage usage = current();
        subscribers.put(emitter, completed);
        publisher.execute(() -> send(emitter, usage));
        return emitter;
    }

    /** Captures memory at the moment the model or context changes. */
    private synchronized void publish() {
        if (subscribers.isEmpty() || publisher.isShutdown()) {
            return;
        }
        final MemoryUsage usage = current();
        final Set<SseEmitter> listeners = Set.copyOf(subscribers.keySet());
        publisher.execute(() -> listeners.forEach(emitter -> send(emitter, usage)));
    }

    /**
     * Converts unsupported native readings into an absent measurement.
     *
     * @return resident process memory, if supported
     */
    private MemoryUsage current() {
        final long bytes = residentMemory == null ? workerBytes : residentMemory.getAsLong();
        return new MemoryUsage(bytes < 0 ? null : bytes);
    }

    /**
     * Delivers a reading to a live browser and retires a disconnected emitter.
     *
     * @param emitter browser connection
     * @param usage captured memory reading
     */
    private void send(final SseEmitter emitter, final MemoryUsage usage) {
        if (!subscribers.containsKey(emitter)) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().data(usage, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException error) {
            subscribers.remove(emitter);
        }
    }

    /** Closes subscriptions and waits briefly for the servlet to finish pending sends. */
    @PreDestroy
    public void shutdown() {
        final Map<SseEmitter, CompletableFuture<Void>> closing;
        synchronized (this) {
            if (publisher.isShutdown()) {
                return;
            }
            if (residentMemory != null) {
                LlamaCpp.setMemoryListener(null);
            }
            closing = Map.copyOf(subscribers);
            subscribers.clear();
            publisher.shutdownNow();
        }
        closing.keySet().forEach(SseEmitter::complete);
        // Completing an emitter schedules an async dispatch. Let it finish before the connector stops.
        CompletableFuture.allOf(closing.values().toArray(CompletableFuture<?>[]::new))
                .completeOnTimeout(null, 1, TimeUnit.SECONDS).join();
    }
}
