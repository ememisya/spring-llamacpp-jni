package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.service.MemoryUsageService;
import com.ememisya.llamacpp.session.SessionDirectory;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Reports the backend process's current RAM usage. */
@RestController
public class MemoryUsageController extends AbstractApplicationController {

    /** Memory readings for connected browsers. */
    private final MemoryUsageService memory;

    /**
     * Connects the event endpoint to the process memory publisher.
     *
     * @param memory resident memory event publisher
     */
    public MemoryUsageController(final MemoryUsageService memory) {
        this.memory = memory;
    }

    /**
     * Opens an event stream for the browser's memory monitor.
     *
     * @param request owner of the stream
     * @return live readings of resident process memory
     */
    @CrossOrigin
    @GetMapping(path = "/v1/memory-usage/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> getMemoryUsage(final HttpServletRequest request) {
        final SseEmitter events = memory.subscribe();
        SessionDirectory.track(request.getSession(false), events);
        // Disable proxy buffering so each sample reaches the browser immediately.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .body(events);
    }
}
