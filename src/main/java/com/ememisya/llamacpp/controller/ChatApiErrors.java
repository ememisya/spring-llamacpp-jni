package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.service.ModelMemoryException;
import com.ememisya.llamacpp.service.SpeechCapacityException;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** Provides consistent JSON errors for chat and model configuration requests. */
@RestControllerAdvice(assignableTypes = {ChatController.class, ModelEntryController.class, ChatFlowController.class,
    ChatStateController.class, FeatureSlotsController.class, VoiceSampleController.class})
public class ChatApiErrors extends AbstractApplicationController {

    /** Server-side diagnostics for failed API requests. */
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatApiErrors.class);

    /**
     * Handles persistence failures before Spring can treat a nested argument
     * exception from entity construction as a client validation error.
     *
     * @param exception database failure with its original cause chain
     * @param request request that triggered the operation
     * @return a server error without database details
     */
    @ExceptionHandler({DataAccessException.class, PersistenceException.class, TransactionException.class, SQLException.class})
    public ResponseEntity<Map<String, String>> handleDatabaseFailure(
            final Exception exception, final HttpServletRequest request) {
        LOGGER.error("Database operation failed for {} {}", request.getMethod(), request.getRequestURI(), exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("message", "Database operation failed. See the server logs for details."));
    }

    /**
     * Identifies the failed allocation so the client can offer appropriate recovery options.
     *
     * @param exception allocation failure associated with a registered model
     * @return the affected model, allocation phase, and guidance
     */
    @ExceptionHandler(ModelMemoryException.class)
    public ResponseEntity<Map<String, Object>> handleModelMemory(final ModelMemoryException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                "code", "MODEL_OUT_OF_MEMORY", "message", exception.getMessage(),
                "modelId", exception.getModelId(), "modelLabel", exception.getModelLabel(),
                "stage", exception.getStage(), "concurrentSpeechContexts", exception.getConcurrentSpeechContexts()));
    }

    /**
     * Reports the encoder limits needed for a truncation decision.
     *
     * @param exception prompt that needs a context decision
     * @return actual token count and available context sizes
     */
    @ExceptionHandler(EncoderContextLimitException.class)
    public ResponseEntity<Map<String, Object>> handleEncoderContext(final EncoderContextLimitException exception) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of(
                "message", exception.getMessage(), "promptTokens", exception.getPromptTokens(),
                "contextSize", exception.getContextSize(), "modelContextSize", exception.getModelContextSize()));
    }

    /**
     * Tells the browser when to retry a clip that could not acquire a context.
     *
     * @param exception temporary speech capacity failure
     * @return retry timing and a machine-readable reason
     */
    @ExceptionHandler(SpeechCapacityException.class)
    public ResponseEntity<Map<String, String>> handleSpeechCapacity(final SpeechCapacityException exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "1")
                .body(Map.of("code", "SPEECH_CAPACITY_REACHED", "message", exception.getReason()));
    }

    /**
     * Preserves an explicit HTTP status raised by an endpoint.
     *
     * @param exception HTTP failure
     * @return JSON error with the status and reason
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(final ResponseStatusException exception) {
        final String detail = message(exception.getReason(), exception.getStatusCode().toString());
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", detail));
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
        return ResponseEntity.badRequest().body(Map.of("message", message(exception.getMessage(), "Invalid request")));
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
                .body(Map.of("message", message(exception.getMessage(), "Native operation failed")));
    }
}
