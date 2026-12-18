package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.service.LlamaCppService;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Shared HTTP behavior for application endpoints and their error handlers. */
public abstract class AbstractApplicationController {

    /** Optional native backend for endpoints that can also operate with the catalog alone. */
    protected final Optional<LlamaCppService> llama;

    /** Creates a controller that needs no native inference. */
    protected AbstractApplicationController() {
        this(Optional.empty());
    }

    /**
     * Supplies the backend when native inference is enabled.
     *
     * @param llama configured inference service
     */
    protected AbstractApplicationController(final Optional<LlamaCppService> llama) {
        this.llama = llama;
    }

    /**
     * Rejects inference requests when the application runs in catalog-only mode.
     *
     * @return enabled native inference service
     */
    protected final LlamaCppService requireBackend() {
        return llama.orElseThrow(()
                -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Inference is disabled"));
    }

    /**
     * Supplies a readable error when an exception has no detail.
     *
     * @param detail message supplied by the failed operation
     * @param fallback default detail
     * @return error message
     */
    protected static String message(final String detail, final String fallback) {
        return detail == null || detail.isBlank() ? fallback : detail;
    }
}
