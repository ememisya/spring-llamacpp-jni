package com.ememisya.llamacpp.session;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Owns the single live lease for each name. Names are for trusted deployments only. */
@Service
public final class SessionDirectory {
    /** Private servlet attribute. */
    private static final String ATTRIBUTE = SessionDirectory.class.getName();
    /** All active logical sessions, indexed by normalized name. */
    private final Map<String, Lease> owners = new HashMap<>();

    /** Passive status and memory requests must never keep a GPU allocated indefinitely. */
    private final long idleNanos;

    /**
     * Inherit the deployed servlet timeout, including when an SSE request holds the cookie open.
     * @param timeout maximum period without API activity
     */
    public SessionDirectory(@Value("${server.servlet.session.timeout:1h}") final Duration timeout) {
        idleNanos = timeout.toNanos();
    }

    /** The servlet container unbinds the lease on timeout and invalidation. */
    private final class Lease implements HttpSessionBindingListener {
        /** Browser streams belong to the lease and must close on takeover. */
        private final Set<SseEmitter> events = ConcurrentHashMap.newKeySet();
        /** Most recent non-monitoring request, measured by a monotonic clock. */
        private long activity = System.nanoTime();
        /** Transferable state. */
        private final Workspace workspace;
        /** Session to invalidate after transferring ownership. */
        private final HttpSession session;

        /**
         * Associates one servlet cookie with the live workspace.
         * @param workspace logical session owner
         * @param session servlet session holding the lease
         */
        Lease(final Workspace workspace, final HttpSession session) {
            this.workspace = workspace;
            this.session = session;
        }

        @Override
        public void valueUnbound(final HttpSessionBindingEvent event) {
            final boolean release;
            synchronized (owners) {
                release = owners.remove(workspace.key, this);
            }
            events.forEach(SseEmitter::complete);
            events.clear();
            if (release) {
                workspace.close();
            }
        }

        /** @param emitter new subscription, closed immediately if the browser was displaced */
        void subscribe(final SseEmitter emitter) {
            synchronized (owners) {
                if (owners.get(workspace.key) == this) {
                    events.add(emitter);
                    emitter.onCompletion(() -> events.remove(emitter));
                    return;
                }
            }
            emitter.complete();
        }
    }

    /**
     * @param session servlet cookie, possibly invalidated during the request
     * @return the attached lease or null if the cookie expired
     */
    private static Lease leaseOf(final HttpSession session) {
        try {
            return session == null ? null : (Lease) session.getAttribute(ATTRIBUTE);
        } catch (final IllegalStateException expired) {
            return null;
        }
    }

    /**
     * Stop publishing readings to the old browser after a transfer.
     * @param session HTTP owner of the event stream
     * @param events new memory stream
     */
    public static void track(final HttpSession session, final SseEmitter events) {
        final Lease lease = leaseOf(session);
        if (lease == null) {
            events.complete();
        } else {
            lease.subscribe(events);
        }
    }

    /**
     * @return active workspace or null for a missing, expired or displaced cookie
     * @param session servlet session holding the lease
     * @param touch true for application work, false for status checks
     */
    Workspace lookup(final HttpSession session, final boolean touch) {
        return lookup(session, touch, null);
    }

    /**
     * @param session servlet session holding the lease
     * @param touch whether an accepted request counts as activity
     * @param expected optional workspace identifier sent by this browser
     * @return owner of the accepted request or null
     */
    Workspace lookup(final HttpSession session, final boolean touch, final String expected) {
        final Lease lease = leaseOf(session);
        synchronized (owners) {
            if (lease == null || owners.get(lease.workspace.key) != lease
                    || (expected != null && !lease.workspace.id.toString().equals(expected))) {
                return null;
            }
            if (touch) {
                lease.activity = System.nanoTime();
            }
            return lease.workspace;
        }
    }

    /**
     * Starts or transfers a workspace, publishing the new lease before releasing the old one.
     * @param session servlet session holding the lease
     * @param username browser display name
     * @return new or transferred workspace
     */
    Workspace claim(final HttpSession session, final String username) {
        final String key = username.toLowerCase(Locale.ROOT);
        final Lease previous;
        final Workspace workspace;
        synchronized (owners) {
            previous = owners.get(key);
            workspace = previous == null ? new Workspace(key, username) : previous.workspace;
            final Lease next = new Lease(workspace, session);
            session.setAttribute(ATTRIBUTE, next);
            owners.put(key, next);
        }
        if (previous != null && previous.session != session) {
            try {
                previous.session.invalidate();
            } catch (final IllegalStateException alreadyExpired) {
                // Concurrent timeout already removed the old cookie.
            }
        }
        return workspace;
    }

    /**
     * Commit only changes submitted by the current browser. Draft keystrokes do not
     * need to upload media from an unchanged transcript.
     * @param session HTTP session for the submitting client
     * @param snapshot most recent browser settings
     */
    void update(final HttpSession session, final ObjectNode snapshot) {
        final Workspace current = Workspace.current();
        final Lease submitted = leaseOf(session);
        synchronized (owners) {
            final Lease lease = owners.get(current.key);
            if (lease == null || lease != submitted || lease.workspace != current) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session transferred");
            }
            if (current.browser != null) {
                for (final String key : List.of("messages", "summaries")) {
                    if (!snapshot.has(key) && current.browser.has(key)) {
                        snapshot.set(key, current.browser.get(key));
                    }
                }
            }
            current.browser = snapshot;
        }
    }

    /** Reap idle workers even when a long-lived event stream prevents servlet expiration. */
    @Scheduled(fixedDelay = 15000)
    void expire() {
        final List<Lease> expired;
        synchronized (owners) {
            final long now = System.nanoTime();
            expired = owners.values().stream().filter(lease -> now - lease.activity >= idleNanos).toList();
            expired.forEach(lease -> owners.remove(lease.workspace.key));
        }
        for (final Lease lease : expired) {
            try {
                lease.session.invalidate();
            } catch (final IllegalStateException alreadyExpired) {
                // Concurrent servlet expiration has already invalidated the old cookie.
            } finally {
                lease.workspace.close();
            }
        }
    }

    /** Also frees idle workers during server shutdown. */
    @PreDestroy
    void shutdown() {
        final List<Lease> leases;
        synchronized (owners) {
            leases = List.copyOf(owners.values());
            owners.clear();
        }
        leases.forEach(lease -> lease.workspace.close());
    }
}
