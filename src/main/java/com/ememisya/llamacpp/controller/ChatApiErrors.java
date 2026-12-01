package com.ememisya.llamacpp.controller;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Provides consistent JSON errors for chat and model configuration requests. */
@RestControllerAdvice(assignableTypes = {ChatController.class, ModelEntryController.class, ChatFlowController.class,
    ChatStateController.class})
public class ChatApiErrors {

    /**
     * Preserves an explicit HTTP status raised by an endpoint.
     *
     * @param exception HTTP failure
     * @return JSON error with the status and reason
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(final ResponseStatusException exception) {
        final String reason = exception.getReason();
        final String message = reason == null || reason.isBlank()
                ? exception.getStatusCode().toString() : reason;
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", message));
    }

    /**
     * Reports invalid request or native arguments.
     *
     * @param exception invalid argument
     * @return JSON error
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleInvalidArgument(
            final IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of("message", message(exception, "Invalid request")));
    }

    /**
     * Reports failed model loading and other native operation failures.
     *
     * @param exception native failure
     * @return JSON error
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleNativeFailure(final IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("message", message(exception, "Native operation failed")));
    }

    /**
     * Picks the exception detail or a stable fallback.
     *
     * @param exception request failure
     * @param fallback default detail
     * @return error message
     */
    private static String message(final RuntimeException exception, final String fallback) {
        final String detail = exception.getMessage();
        return detail == null || detail.isBlank() ? fallback : detail;
    }
}
