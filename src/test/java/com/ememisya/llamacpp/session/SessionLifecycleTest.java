package com.ememisya.llamacpp.session;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Servlet lease and scoped resource lifecycle without an application server. */
class SessionLifecycleTest {
    /** Idle threshold under test. */
    private final SessionDirectory directory = new SessionDirectory(Duration.ofHours(1));
    /** Servlet cookie used by the first browser. */
    private final MockHttpSession first = new MockHttpSession();
    /** Live application state held independently of the cookie. */
    private final Workspace owner = directory.claim(first, "Dana");

    /** Do not allow the test runner to retain session state. */
    @AfterEach
    void release() {
        Workspace.bind(null);
        directory.shutdown();
    }

    /** A late request may have passed the filter immediately before takeover. */
    @Test
    void rejectsAnInFlightUpdateFromTheReplacedBrowser() {
        Workspace.bind(owner);
        final var json = JsonNodeFactory.instance;
        directory.update(first, json.objectNode().put("draft", "original"));
        final var replacement = new MockHttpSession();
        assertSame(owner, directory.claim(replacement, "DANA"));
        assertNull(directory.lookup(first, true));
        final var denied = assertThrows(ResponseStatusException.class,
                () -> directory.update(first, json.objectNode().put("draft", "late")));
        assertEquals(HttpStatus.UNAUTHORIZED, denied.getStatusCode());
        assertEquals("original", owner.browser.path("draft").asText());
        directory.update(replacement, json.objectNode().put("draft", "updated"));
        assertEquals("updated", owner.browser.path("draft").asText());
    }

    /** Closed or displaced browsers must stop receiving events, including delayed subscriptions. */
    @Test
    void closesOldStreamsOnTransferAndNewStreamsOnExpiry() {
        final var old = mock(SseEmitter.class);
        SessionDirectory.track(first, old);
        final var replacement = new MockHttpSession();
        directory.claim(replacement, "dana");
        verify(old).complete();
        final var active = mock(SseEmitter.class);
        SessionDirectory.track(replacement, active);
        replacement.invalidate();
        verify(active).complete();
        final var late = mock(SseEmitter.class);
        SessionDirectory.track(first, late);
        verify(late).complete();
    }

    /** The servlet container may omit an expired cookie before the controller subscribes. */
    @Test
    void refusesStreamsWithoutALiveLease() {
        final var absent = mock(SseEmitter.class);
        final var anonymous = mock(SseEmitter.class);
        SessionDirectory.track(null, absent);
        SessionDirectory.track(new MockHttpSession(), anonymous);
        verify(absent).complete();
        verify(anonymous).complete();
    }

    /**
     * @param path passive stream or stale client operation
     * @throws Exception if filtering fails
     */
    @ParameterizedTest
    @ValueSource(strings = {"/v1/memory-usage/events", "/v1/model-entries"})
    void passiveOrRejectedRequestsCannotKeepWorkersAlive(final String path) throws Exception {
        final var disposed = new AtomicInteger();
        owner.register("worker", disposed::incrementAndGet);
        final Object lease = first.getAttribute(SessionDirectory.class.getName());
        ReflectionTestUtils.setField(lease, "activity", System.nanoTime() - Duration.ofMinutes(61).toNanos());
        final var request = new MockHttpServletRequest("GET", path);
        request.setSession(first);
        final boolean monitor = path.endsWith("/events");
        request.addHeader("X-Workspace", monitor ? owner.id.toString() : "displaced");
        final var response = new MockHttpServletResponse();
        new SessionConfiguration().sessionAccess(directory).doFilter(request, response,
                (input, output) -> assertSame(owner, Workspace.current()));
        assertEquals(monitor ? 200 : 401, response.getStatus());
        assertThrows(ResponseStatusException.class, Workspace::current);
        directory.expire();
        assertTrue(first.isInvalid());
        assertEquals(1, disposed.get());
    }

    /** Queued work must never regain a closed workspace or overwrite another binding. */
    @Test
    void restoresTheCallingThreadAfterExpiredWorkAndDisposesOnlyOnce() {
        final var scope = new WorkspaceScope();
        final var releases = new AtomicInteger();
        Workspace.bind(owner);
        assertEquals(owner.id.toString(), scope.getConversationId());
        assertNull(scope.resolveContextualObject("request"));
        final Object registration = scope.get("transfer", Object::new);
        scope.registerDestructionCallback("transfer", releases::incrementAndGet);
        assertSame(registration, scope.remove("transfer"));
        scope.registerDestructionCallback("worker", releases::incrementAndGet);
        final var late = Workspace.wrap(() -> scope.get("worker", Object::new));
        final var other = directory.claim(new MockHttpSession(), "Other");
        Workspace.bind(other);
        first.invalidate();
        assertThrows(ResponseStatusException.class, late::run);
        assertSame(other, Workspace.current());
        assertThrows(ResponseStatusException.class, () -> owner.get("worker", Object::new));
        owner.close();
        assertEquals(1, releases.get());
    }

    /** Overlarge requests must leave the last valid draft and the owner intact. */
    @Test
    void oversizedSnapshotIsRejectedWithoutInvalidatingSession() {
        Workspace.bind(owner);
        final var snapshot = JsonNodeFactory.instance.objectNode().put("draft", "keep");
        directory.update(first, snapshot);
        final var request = mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(request.getContentLengthLong()).thenReturn((32L << 20) + 1);
        final var controller = new SessionController(directory);
        final var error = assertThrows(ResponseStatusException.class,
                () -> controller.updateBrowser(request, JsonNodeFactory.instance.objectNode()));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.getStatusCode());
        assertSame(owner, directory.lookup(first, false));
        assertSame(snapshot, owner.browser);
    }

    /** Application shutdown must revoke the session even if the container keeps the cookie. */
    @Test
    void revokesAllLeasesOnServerShutdown() {
        final var releases = new AtomicInteger();
        owner.register("worker", releases::incrementAndGet);
        final var second = new MockHttpSession();
        directory.claim(second, "Robin").register("worker", releases::incrementAndGet);
        directory.shutdown();
        assertNull(directory.lookup(first, false));
        assertNull(directory.lookup(second, true));
        assertEquals(2, releases.get());
        assertFalse(second.isInvalid());
        second.invalidate();
        assertEquals(2, releases.get());
    }
}
