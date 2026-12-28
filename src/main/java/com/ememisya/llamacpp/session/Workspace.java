package com.ememisya.llamacpp.session;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Logical session transferred as a unit when another browser claims the same name. */
public final class Workspace {
    /** A process-backed resource can fail before the rest of its session. */
    public interface Resource {
        /** @return whether Spring must create a replacement before the next call */
        boolean retired();
    }

    /** Bound only for the duration of a request or inference job. */
    private static final ThreadLocal<Workspace> CURRENT = new ThreadLocal<>();

    /** Unique cache key, unrelated to the servlet cookie or username. */
    final UUID id = UUID.randomUUID();
    /** Persisted working catalog key. Never included in a saved state. */
    final String key;
    /** Current browser's display name. */
    final String username;
    /** Session-owned Spring beans. */
    private final Map<String, Object> beans = new HashMap<>();
    /** Shutdown actions run once on expiry or explicit logout. */
    private final Map<String, Runnable> cleanup = new LinkedHashMap<>();
    /** Prevents pending jobs recreating a worker after session expiry. */
    private volatile boolean closed;
    /** Latest browser transcript for takeover. */
    volatile ObjectNode browser;

    /**
     * Creates a new session without allocating any native resources.
     * @param key normalized catalog owner
     * @param username browser display name
     */
    Workspace(final String key, final String username) {
        this.key = key;
        this.username = username;
    }

    /** @return owner of the working catalog used by this request */
    public static String key() {
        return current().key;
    }

    /** @return active session, failing closed outside a bound request or task */
    static Workspace current() {
        final Workspace workspace = CURRENT.get();
        if (workspace == null || workspace.closed) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session ended");
        }
        return workspace;
    }

    /**
     * Attaches a workspace and returns the previous binding.
     * @param workspace logical session owner
     * @return previous binding
     */
    static Workspace bind(final Workspace workspace) {
        final Workspace previous = CURRENT.get();
        if (workspace == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(workspace);
        }
        return previous;
    }

    /**
     * Propagates ownership to a pooled thread without carrying a servlet request.
     * @param work task to execute on a worker thread
     * @return a task bound to the issuing workspace
     */
    public static Runnable wrap(final Runnable work) {
        final Workspace owner = CURRENT.get();
        return () -> {
            final Workspace previous = bind(owner);
            try {
                work.run();
            } finally {
                bind(previous);
            }
        };
    }

    /**
     * Resolves a scoped dependency even when constructing another scoped bean.
     * @param name scoped bean name
     * @param factory Spring bean factory for this dependency
     * @return the scoped instance
     */
    synchronized Object get(final String name, final ObjectFactory<?> factory) {
        if (closed) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session ended");
        }
        if (beans.get(name) instanceof Resource resource && resource.retired()) {
            final Runnable dispose = cleanup.remove(name);
            beans.remove(name);
            if (dispose != null) {
                dispose.run();
            }
        }
        if (!beans.containsKey(name)) {
            beans.put(name, factory.getObject());
        }
        return beans.get(name);
    }

    /**
     * Removes the scoped object and transfers disposal to Spring.
     * @param name scoped bean name
     * @return the removed dependency
     */
    synchronized Object remove(final String name) {
        cleanup.remove(name);
        return beans.remove(name);
    }

    /**
     * Registers lifecycle callbacks under the same lock as bean creation.
     * @param name scoped bean name
     * @param callback destruction handler
     */
    synchronized void register(final String name, final Runnable callback) {
        cleanup.put(name, callback);
    }

    /** Drops all transient state, including a worker blocked inside a native call. */
    void close() {
        final Map<String, Runnable> callbacks;
        synchronized (this) {
            closed = true;
            browser = null;
            callbacks = new LinkedHashMap<>(cleanup);
            cleanup.clear();
            beans.clear();
        }
        callbacks.values().forEach(Runnable::run);
    }
}
