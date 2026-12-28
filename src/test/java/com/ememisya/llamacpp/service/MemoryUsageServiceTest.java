package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.controller.MemoryUsageController;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.session.SessionController;
import com.ememisya.llamacpp.session.SessionDirectory;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies memory events are delivered, ordered, and closed with the application. */
class MemoryUsageServiceTest {
    /** @return an active lease for the standalone memory controller */
    private MockHttpSession login() {
        final var request = new MockHttpServletRequest();
        new SessionController(new SessionDirectory(Duration.ofHours(1))).start(request, new SessionController.Login("Test"));
        return (MockHttpSession) request.getSession();
    }

    /** @throws Exception if the async HTTP stream cannot deliver its readings */
    @Test
    void publishesInitialAndUpdatedMemoryReadingsOverHttp() throws Exception {
        final var bytes = new AtomicLong(4096);
        final var executor = Executors.newSingleThreadExecutor();
        final var memory = new MemoryUsageService(bytes::get, executor);
        memory.start();
        try {
            ReflectionTestUtils.invokeMethod(LlamaCpp.class, "memoryChanged");
            final var mvc = MockMvcBuilders.standaloneSetup(new MemoryUsageController(memory)).build();
            final MvcResult response = mvc.perform(get("/v1/memory-usage/events").session(login()))
                    .andExpect(request().asyncStarted())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("X-Accel-Buffering", "no"))
                    .andReturn();
            bytes.set(-1);
            ReflectionTestUtils.invokeMethod(LlamaCpp.class, "memoryChanged");
            executor.submit(() -> Boolean.TRUE).get(5, TimeUnit.SECONDS);
            memory.shutdown();
            mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
            final String body = response.getResponse().getContentAsString();
            final int initial = body.indexOf("data:{\"usedBytes\":4096}");
            assertTrue(initial >= 0, body);
            assertTrue(body.indexOf("data:{\"usedBytes\":null}") > initial, body);
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                    memory::subscribe).getStatusCode());
        } finally {
            memory.shutdown();
        }
    }

    /** Disconnect callbacks release subscriptions without waiting for a later broadcast. */
    @Test
    void removesDisconnectedEmitters() {
        final var executor = Executors.newSingleThreadExecutor();
        final var memory = new MemoryUsageService(() -> 1024L, executor);
        try {
            final SseEmitter disconnected = memory.subscribe();
            final var completion = (Runnable) ReflectionTestUtils.getField(disconnected, "completionCallback");
            completion.run();
            final SseEmitter failed = memory.subscribe();
            final Object callback = ReflectionTestUtils.getField(failed, "errorCallback");
            ReflectionTestUtils.invokeMethod(callback, "accept", new IOException("Client disconnected"));
            final var subscribers = (Map<?, ?>) ReflectionTestUtils.getField(memory, "subscribers");
            assertTrue(subscribers.isEmpty());
        } finally {
            memory.shutdown();
        }
    }

    /** @throws Exception if a disconnected browser blocks the publisher */
    @Test
    void discardsAClosedStreamWhenDeliveryFails() throws Exception {
        final var executor = Executors.newSingleThreadExecutor();
        final var release = new CountDownLatch(1);
        executor.submit(() -> release.await(5, TimeUnit.SECONDS));
        final var memory = new MemoryUsageService(() -> 4096L, executor);
        try {
            final SseEmitter emitter = memory.subscribe();
            emitter.complete();
            release.countDown();
            executor.submit(() -> Boolean.TRUE).get(5, TimeUnit.SECONDS);
            final var subscribers = (Map<?, ?>) ReflectionTestUtils.getField(memory, "subscribers");
            assertTrue(subscribers.isEmpty());
        } finally {
            release.countDown();
            memory.shutdown();
        }
    }

    /**
     * A disconnect can race with the initial reading queued by subscribe.
     *
     * @throws Exception if the HTTP stream cannot be opened
     */
    @Test
    void dropsQueuedReadingAfterDisconnect() throws Exception {
        final var executor = mock(ExecutorService.class);
        final var memory = new MemoryUsageService(() -> 1024L, executor);
        final var mvc = MockMvcBuilders.standaloneSetup(new MemoryUsageController(memory)).build();
        final var stream = mvc.perform(get("/v1/memory-usage/events").session(login()))
                .andExpect(request().asyncStarted()).andReturn();
        final var reading = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(reading.capture());

        stream.getRequest().getAsyncContext().complete();
        reading.getValue().run();
        assertEquals("", stream.getResponse().getContentAsString());
        memory.shutdown();
    }

    /** Native notifications are harmless both during publisher shutdown and after listener removal. */
    @Test
    void ignoresLateNativeEvents() {
        final var executor = Executors.newSingleThreadExecutor();
        final var readings = new AtomicLong();
        final var memory = new MemoryUsageService(readings::incrementAndGet, executor);
        memory.start();
        try {
            final var stream = memory.subscribe();
            // Simulate a stopped publisher while a native callback can still reach the service.
            executor.shutdown();
            ReflectionTestUtils.invokeMethod(LlamaCpp.class, "memoryChanged");
            assertEquals(1L, readings.get());
            stream.complete();
        } finally {
            LlamaCpp.setMemoryListener(null);
            executor.shutdownNow();
        }
        ReflectionTestUtils.invokeMethod(LlamaCpp.class, "memoryChanged");
        assertEquals(1L, readings.get());
    }
}
