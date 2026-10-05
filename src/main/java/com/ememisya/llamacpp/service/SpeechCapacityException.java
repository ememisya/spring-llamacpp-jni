package com.ememisya.llamacpp.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A speech request can be retried when a context becomes available. */
public class SpeechCapacityException extends ResponseStatusException {

    /** Serial version identifier. */
    private static final long serialVersionUID = 1L;

    /** Reports temporary exhaustion of speech capacity. */
    public SpeechCapacityException() {
        super(HttpStatus.TOO_MANY_REQUESTS, "All speech contexts are busy");
    }
}
