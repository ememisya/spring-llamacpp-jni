package com.ememisya.llamacpp.controller;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatParamsLog;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.ememisya.llamacpp.repository.ChatParamsLogRepository;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import com.ememisya.llamacpp.repository.ChatMessageRepository;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.ememisya.llamacpp.model.ChatParamsLogIdentifierModel;
import com.ememisya.llamacpp.model.ApplicationConfigModel;
import com.ememisya.llamacpp.model.ClassifierRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * REST controller exposing endpoints for chat completions, logging, and
 * context-sensitive llama.cpp interactions.
 *
 * <p>
 * This controller provides:</p>
 * <ul>
 * <li>Retrieval of the most recent {@link ChatParamsLog}</li>
 * <li>Persistence of {@link ChatParams} and associated logs</li>
 * <li>Chat completions with automatic context rebuild when SYSTEM messages
 * change</li>
 * </ul>
 */
@RestController
@RequestMapping("/v1/chat")
public class ChatController {

    /**
     * Repository for persisting and retrieving completions parameter logs.
     */
    @Autowired
    private ChatParamsLogRepository chatParamsLogRepository;

    /**
     * Repository for persisting {@link ChatParams} entities.
     */
    @Autowired
    private ChatParamsRepository chatParamsRepository;

    /**
     * Repository for persisting {@link ChatMessage} entities.
     */
    @Autowired
    private ChatMessageRepository chatMessageRepository;

    /**
     * Service responsible for interacting with the native llama.cpp backend.
     */
    @Autowired(required = false)
    private LlamaCppService llama;

    /**
     * Cached SHA‑256 digest of the last SYSTEM message block. Used to detect
     * when the llama.cpp context must be rebuilt.
     */
    private byte[] lastContextHash;

    /**
     * Default constructor required by Spring.
     */
    public ChatController() {
    }

    /**
     * Retrieves the most recent {@link ChatParamsLog} entry before the given
     * timestamp.
     *
     * @param time optional timestamp; if omitted, the current time is used
     * @return the most recent log entry
     * @throws ResponseStatusException if no entries exist before the timestamp
     */
    @CrossOrigin
    @GetMapping("/last")
    public ChatParamsLog getLastEntry(
            @RequestParam(required = false) final LocalDateTime time) {

        final LocalDateTime effectiveTime
                = (time == null) ? LocalDateTime.now() : time;

        return chatParamsLogRepository
                .findFirstByTimestampLessThanOrderByTimestampDesc(effectiveTime)
                .orElseThrow(()
                        -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "No log entries found"
                )
                );
    }

    /**
     * Returns a list of {@link ChatParamsLogIdentifierModel} identifiers.
     *
     * @param year selected year to return entries for
     * @return List of {@link ChatParamsLogIdentifierModel}s for given year.
     */
    @CrossOrigin
    @GetMapping("/chat-params-log-identifiers")
    public List<ChatParamsLogIdentifierModel> getChatParamsLogIdentifierModels(
            @RequestParam final Integer year) {
        return chatParamsLogRepository.findByYear(year);
    }

    /**
     * Deletes a saved completions state.
     *
     * @param id state ID
     */
    @CrossOrigin
    @DeleteMapping("/chat-params-log")
    public void deleteChatParamsLog(@RequestParam final Long id) {
        final ChatParamsLog found = chatParamsLogRepository
                .findById(id)
                .orElseThrow(()
                        -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "State not found"
                ));
        chatParamsLogRepository.delete(found);
    }

    /**
     * Loads a saved completions state.
     *
     * @param id state ID
     * @return complete ChatParamsLog
     */
    @CrossOrigin
    @GetMapping("/chat-params-log")
    public ChatParamsLog getChatParamsLog(@RequestParam final Long id) {

        return chatParamsLogRepository
                .findById(id)
                .orElseThrow(()
                        -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "State not found"
                ));
    }

    /**
     * Persists a {@link ChatParams} instance and creates a corresponding log
     * entry.
     *
     * @param requestBody the completions parameters to persist
     * @return Persisted {@link ChatParams} entry
     */
    @CrossOrigin
    @PostMapping("/chat-params-log")
    public ChatParamsLog postChatParamsLog(@RequestBody final ChatParams requestBody) {
        final List<ChatMessage> persistentMessages = new ArrayList<>();
        if (requestBody.getMessages() != null
                && !requestBody.getMessages().isEmpty()) {
            int size = requestBody.getMessages().size();
            for (int i = 0; i < size; i++) {
                final ChatMessage transientChatMessage
                        = requestBody.getMessages().remove(0);
                transientChatMessage.setId(null);
                persistentMessages.add(
                        chatMessageRepository.save(transientChatMessage));
            }
        }
        requestBody.setId(null);
        requestBody.setMessages(new ArrayList<>());
        final ChatParams persistedParams
                = chatParamsRepository.save(requestBody);
        persistedParams.getMessages().addAll(persistentMessages);
        final ChatParamsLog log = new ChatParamsLog(
                LocalDateTime.now(), chatParamsRepository.save(
                persistedParams));
        return chatParamsLogRepository.save(log);
    }

    /**
     * Generates a chat completion using llama.cpp. If SYSTEM messages differ
     * from the previous request, the llama.cpp context is rebuilt
     * automatically.
     *
     * @param requestBody the completions parameters including messages and
     * model settings
     * @param forceNewContext if true, then a new context is forced
     * @return the generated assistant response
     * @throws NoSuchAlgorithmException if SHA‑256 is unavailable
     */
    @CrossOrigin
    @PostMapping("/completions")
    public String postCompletions(@RequestBody final ChatParams requestBody,
            @RequestParam(required = false) final boolean forceNewContext)
            throws NoSuchAlgorithmException {

        if (forceNewContext || checkContextChanged(requestBody)) {
            llama.freeContext();
            llama.initializeContext(
                    requestBody.getContextSize(),
                    requestBody.getBatchSize(),
                    requestBody.getuBatchSize()
            );
        }

        try {
            return llama.generate(requestBody);
        } catch (final IllegalStateException e) {
            lastContextHash = null;
            throw e;
        }
    }

    /**
     * Returns token embeddings, or generated text when decoding is requested.
     *
     * @param requestBody request containing messages and context settings
     * @param applyTemplate whether to apply the model's chat template
     * @param withEmbeddings whether to include encoder embeddings with decoded text
     * @param decode whether to generate text with the decoder after encoding
     * @return JSON encoder result
     */
    @CrossOrigin
    @PostMapping("/encoder")
    public String postEncoder(@RequestBody final ChatParams requestBody,
            @RequestParam(required = false, defaultValue = "false") final boolean applyTemplate,
            @RequestParam(required = false, defaultValue = "false") final boolean withEmbeddings,
            @RequestParam(name = "decode", defaultValue = "false") final boolean decode) {
        lastContextHash = null;
        return llama.encode(requestBody, applyTemplate, withEmbeddings, decode);
    }

    /**
     * Returns a JSON message for request errors while preserving their status.
     *
     * @param exception request failure raised by a controller endpoint
     * @return error response containing the failure message
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleResponseStatusException(
            final ResponseStatusException exception) {
        final String reason = exception.getReason();
        final String message = reason == null || reason.isBlank()
                ? exception.getStatusCode().toString() : reason;
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", message));
    }

    /**
     * Returns a 400 response for invalid native or request arguments.
     *
     * @param exception invalid request or unsupported operation
     * @return error response containing the exception message
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgumentException(
            final IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(Map.of("message", errorMessage(exception, "Invalid request")));
    }

    /**
     * Returns a 500 response for native inference and runtime failures.
     *
     * @param exception native operation failure
     * @return error response containing the exception message
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleIllegalStateException(
            final IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("message", errorMessage(exception, "Native operation failed")));
    }

    /**
     * Extracts a useful message from an exception, falling back when it is blank.
     *
     * @param exception exception to inspect
     * @param fallback message used when the exception has none
     * @return nonblank error text
     */
    private static String errorMessage(final RuntimeException exception, final String fallback) {
        final String message = exception.getMessage();
        return message == null || message.isBlank() ? fallback : message;
    }

    /**
     * Classifies encoder embeddings with a supported classifier.
     *
     * @param type classifier identifier, currently bert-go-emotion
     * @param requestBody request containing token-by-dimension embeddings
     * @return classifier scores as JSON
     * @throws ResponseStatusException when the classifier type or embeddings
     * are invalid
     */
    @CrossOrigin
    @PostMapping("/classifier")
    public String postClassifier(@RequestParam final String type,
            @RequestBody final ClassifierRequest requestBody) {
        if (!"bert-go-emotion".equals(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown classifier type");
        }
        if (requestBody == null || requestBody.getEmbeddings() == null
                || requestBody.getEmbeddings().length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Embeddings are required");
        }
        final String result = llama.classifyEmbeddings(type, requestBody.getEmbeddings());
        return result;
    }

    /**
     * Generates Parler audio from the last user message and the supplied
     * sampling and context parameters.
     *
     * @param requestBody request parameters containing the spoken text,
     * sampling settings, and optional T5 embeddings
     * @return generated audio as base64 encoded PCM
     */
    @CrossOrigin
    @PostMapping({"/tts", "/tts-default"})
    public String postTts(@RequestBody final ChatParams requestBody) {
        applyTtsSettings(requestBody, llama.getTtsSettings());
        requestBody.setContextSize(Math.max(1, Math.min(requestBody.getContextSize(), 4096)));
        lastContextHash = null;
        llama.freeContext();
        return llama.generateTts(requestBody, requestBody.getEmbeddings());
    }

    /**
     * Applies configured Parler overrides to each TTS request.
     *
     * @param request request settings to update
     * @param settings optional overrides from application configuration
     */
    private void applyTtsSettings(
            final ChatParams request,
            final LlamaCppService.TtsSettings settings) {
        if (settings == null) {
            return;
        }
        if (settings.getContextLength() != null) {
            request.setContextSize(settings.getContextLength());
        }
        if (settings.getBatchSize() != null) {
            request.setBatchSize(settings.getBatchSize());
        }
        if (settings.getuBatchSize() != null) {
            request.setuBatchSize(settings.getuBatchSize());
        }
        if (settings.getTemperature() != null) {
            request.setTemperature(settings.getTemperature());
        }
        if (settings.getTopK() != null) {
            request.setTopK(settings.getTopK());
        }
        if (settings.getMaxTokens() != null) {
            request.setMaxTokens(settings.getMaxTokens());
        }
        if (settings.getMinP() != null) {
            request.setMinP(settings.getMinP());
        }
        if (settings.getRngSeed() != null) {
            request.setRngSeed(settings.getRngSeed());
        }
    }

    /**
     * Reloads the model in current GPU and shared memory.
     *
     * @param modelIndex the model index to select
     */
    @CrossOrigin
    @PostMapping("/reload-model")
    public void postReloadModel(
            @RequestParam(required = false) final int modelIndex) {
        llama.freeContext();
        llama.freeModel();
        llama.loadModel(modelIndex, modelIndex);
        lastContextHash = null;
    }

    /**
     * Returns the slot for last model loaded.
     *
     * @return model slot index
     */
    @CrossOrigin
    @GetMapping("/model-slot")
    public int getModelSlot() {
        return llama.getLoadedSlot();
    }

    /**
     * Returns the model labels
     *
     * @return size of modelPath list
     */
    @CrossOrigin
    @GetMapping("/models-list")
    public List<String> getModelsList() {
        final List<String> models = new ArrayList<>();
        for (int i = 0; i < llama.getModelPath().size(); i++) {
            if (i < llama.getModelLabel().size()) {
                models.add(llama.getModelLabel().get(i));
            } else {
                models.add("#" + i);
            }
        }
        return models;
    }

    /**
     * Returns feature slots and the TTS description template used by the frontend.
     *
     * @return configured encoder/TTS slots and the TTS description template
     */
    @CrossOrigin
    @GetMapping("/application-config")
    public ApplicationConfigModel getApplicationConfig() {
        final LlamaCppService.FeatureSlots slots = llama.getFeatureSlots();
        final LlamaCppService.TtsSettings ttsSettings = llama.getTtsSettings();
        return new ApplicationConfigModel(
                new ApplicationConfigModel.FeatureSlots(
                        slots.getBertEncoderSlot(),
                        slots.getT5EncoderSlot(),
                        slots.getTtsModelSlot()),
                llama.getTtsDescription(),
                new ApplicationConfigModel.TtsSettings(
                        ttsSettings.getContextLength(),
                        ttsSettings.getBatchSize(),
                        ttsSettings.getuBatchSize(),
                        ttsSettings.getTemperature(),
                        ttsSettings.getTopK(),
                        ttsSettings.getMaxTokens(),
                        ttsSettings.getMinP(),
                        ttsSettings.getRngSeed()));
    }

    /**
     * Returns the number of tokens in the current request body
     *
     * @param requestBody the completions parameters including messages and
     * model settings
     * @return the generated assistant response
     */
    @CrossOrigin
    @PostMapping("/token-count")
    public Integer getTokenCount(@RequestBody final ChatParams requestBody) {
        try {
            if (!llama.isContextInitialized()) {
                llama.initializeContext(
                        requestBody.getContextSize(),
                        requestBody.getBatchSize(),
                        requestBody.getuBatchSize()
                );
            }
            return llama.getTokenCount(requestBody);
        } catch (final IllegalStateException e) {
            lastContextHash = null;
            throw e;
        }
    }

    /**
     * Computes a SHA‑256 digest over all SYSTEM messages in the request. Uses
     * incremental hashing to avoid large intermediate string allocations.
     *
     * @param requestBody the incoming completions parameters
     * @return the computed SHA‑256 digest
     * @throws NoSuchAlgorithmException if SHA‑256 is unavailable
     */
    private byte[] getContextHash(final ChatParams requestBody)
            throws NoSuchAlgorithmException {

        final MessageDigest digest = MessageDigest.getInstance("SHA-256");

        if (requestBody.getMessages() != null) {
            for (final ChatMessage message : requestBody.getMessages()) {
                if (message.getRole() == ChatMessageRole.SYSTEM) {
                    final String text = message.getContent();
                    if (text != null) {
                        digest.update(text.getBytes(StandardCharsets.UTF_8));
                    }
                }
            }
            digest.update(Integer.toString(requestBody.getContextSize()).getBytes());
            digest.update(Integer.toString(requestBody.getBatchSize()).getBytes());
            digest.update(Integer.toString(requestBody.getuBatchSize()).getBytes());
            digest.update(Integer.toString(requestBody.getRngSeed()).getBytes());
            digest.update(Integer.toString(requestBody.getDryAllowedLength()).getBytes());
            digest.update(Integer.toString(requestBody.getDryPenaltyLastN()).getBytes());
            digest.update(Integer.toString(requestBody.getPenaltyLastN()).getBytes());
            digest.update(Float.toString(requestBody.getDryBase()).getBytes());
            digest.update(Float.toString(requestBody.getDryMultiplier()).getBytes());
            digest.update(Float.toString(requestBody.getDynamicTemperature()).getBytes());
            digest.update(Float.toString(requestBody.getFreqPenalty()).getBytes());
            digest.update(Float.toString(requestBody.getMinP()).getBytes());
            digest.update(Float.toString(requestBody.getPresencePenalty()).getBytes());
            digest.update(Float.toString(requestBody.getRepeatPenalty()).getBytes());
            digest.update(Float.toString(requestBody.getTemperature()).getBytes());
        }

        return digest.digest();
    }

    /**
     * Determines whether SYSTEM messages have changed since the last request.
     * If so, the llama.cpp context must be rebuilt.
     *
     * @param requestBody the incoming completions parameters
     * @return true if SYSTEM messages changed; false otherwise
     * @throws NoSuchAlgorithmException if SHA‑256 is unavailable
     */
    private boolean checkContextChanged(final ChatParams requestBody)
            throws NoSuchAlgorithmException {

        final byte[] currentHash = getContextHash(requestBody);
        final boolean rebuildContext = !Arrays.equals(currentHash, lastContextHash);

        lastContextHash = currentHash;
        return rebuildContext;
    }
}
