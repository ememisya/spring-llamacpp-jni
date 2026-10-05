package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.controller.MemoryUsageController;
import com.ememisya.llamacpp.jni.LlamaCpp;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies memory events are delivered, ordered, and closed with the application. */
class MemoryUsageServiceTest {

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
            final MvcResult response = mvc.perform(get("/v1/memory-usage/events"))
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
}
