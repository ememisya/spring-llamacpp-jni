package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ClassifierRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.service.LlamaCppService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** REST endpoints for model inference and saved conversations. */
@RestController
@RequestMapping("/v1/chat")
public class ChatController {

    /**
     * Repository used by the legacy endpoint that looks up the latest state by time.
     */
    private final ChatStateRepository chatStateRepository;

    /**
     * Service responsible for interacting with the native llama.cpp backend.
     */
    private final Optional<LlamaCppService> llama;

    /**
     * Creates the inference controller and latest-state lookup.
     *
     * @param chatStateRepository repository for saved states
     * @param llama native inference backend, when enabled
     */
    public ChatController(final ChatStateRepository chatStateRepository,
            final Optional<LlamaCppService> llama) {
        this.chatStateRepository = chatStateRepository;
        this.llama = llama;
    }

    /**
     * Retrieves the most recent {@link ChatState} entry before the given
     * timestamp.
     *
     * @param time optional timestamp; if omitted, the current time is used
     * @return the most recent log entry
     * @throws ResponseStatusException if no entries exist before the timestamp
     */
    @CrossOrigin
    @GetMapping("/last")
    @Transactional(readOnly = true)
    public LegacyChatState getLastEntry(
            @RequestParam(required = false) final LocalDateTime time) {

        final LocalDateTime effectiveTime
                = (time == null) ? LocalDateTime.now() : time;

        return chatStateRepository
                .findFirstByTimestampLessThanOrderByTimestampDesc(effectiveTime)
                .map(LegacyChatState::from)
                .orElseThrow(()
                        -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "No log entries found"
                )
                );
    }

    /**
     * Legacy saved state with the transcript nested in the parameter object.
     *
     * @param id state ID
     * @param timestamp creation time
     * @param chatParams former combined response
     */
    public record LegacyChatState(Long id, LocalDateTime timestamp, ChatRequest chatParams) {

        /**
         * Adapts a saved state to the former JSON layout.
         *
         * @param state saved chat state
         * @return legacy view
         */
        private static LegacyChatState from(final ChatState state) {
            final ChatParams saved = state.getActiveChatParams();
            final ChatParams params = saved == null ? new ChatParams() : new ChatParams(saved);
            if (saved != null) {
                params.setId(saved.getId());
            }
            final ChatRequest request = new ChatRequest(params, List.copyOf(state.getMessages()));
            final ModelEntry active = state.getActiveModel();
            request.setModelEntryId(active == null ? (saved == null ? null : saved.getModelEntryId())
                    : active.getSourceModelId());
            return new LegacyChatState(state.getId(), state.getTimestamp(), request);
        }
    }

    /**
     * Generates a chat completion on the requested model.
     *
     * @param requestBody prompt and generation settings
     * @param forceNewContext whether to discard the current context
     * @return assistant response
     */
    @CrossOrigin
    @PostMapping("/completions")
    public String postCompletions(@RequestBody final ChatRequest requestBody,
            @RequestParam(required = false) final boolean forceNewContext) {
        return requireBackend().generate(requestBody, forceNewContext);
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
    public String postEncoder(@RequestBody final ChatRequest requestBody,
            @RequestParam(required = false, defaultValue = "false") final boolean applyTemplate,
            @RequestParam(required = false, defaultValue = "false") final boolean withEmbeddings,
            @RequestParam(name = "decode", defaultValue = "false") final boolean decode) {
        return requireBackend().encode(requestBody, applyTemplate, withEmbeddings, decode);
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
        return requireBackend().classifyEmbeddings(type, requestBody.getEmbeddings());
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
    @PostMapping("/tts")
    public String postTts(@RequestBody final ChatRequest requestBody) {
        return requireBackend().generateTts(requestBody);
    }

    /**
     * Counts the tokens in a prompt on the requested model.
     *
     * @param requestBody prompt and model settings
     * @return prompt token count
     */
    @CrossOrigin
    @PostMapping("/token-count")
    public Integer getTokenCount(@RequestBody final ChatRequest requestBody) {
        return requireBackend().getTokenCount(requestBody);
    }

    /** @return native inference backend, when enabled */
    private LlamaCppService requireBackend() {
        return llama.orElseThrow(() ->
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Inference is disabled"));
    }
}
