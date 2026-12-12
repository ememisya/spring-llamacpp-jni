package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.SummaryRequest;
import com.ememisya.llamacpp.model.ChatTurnPreview;
import com.ememisya.llamacpp.model.ClassifierRequest;
import com.ememisya.llamacpp.model.TtsStreamRequest;
import com.ememisya.llamacpp.model.TtsClipRequest;
import com.ememisya.llamacpp.service.ChatTurnService;
import com.ememisya.llamacpp.service.LlamaCppService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * REST endpoints for model inference.
 */
@RestController
@RequestMapping("/v1/chat")
public class ChatController {

    /** Binds browser inference requests to the cache that owns their turn. */
    private static final String TURN_SERVER_HEADER = "X-Chat-Server";

    /**
     * Native inference backend, when enabled.
     */
    private final Optional<LlamaCppService> llama;

    /**
     * Cached steps for reconnecting browsers.
     */
    private final ChatTurnService turns;

    /**
     * @param llama native inference backend, when enabled
     * @param turns resumable turn service
     */
    public ChatController(final Optional<LlamaCppService> llama, final ChatTurnService turns) {
        this.llama = llama;
        this.turns = turns;
    }

    /**
     * Generates a chat completion on the requested model.
     *
     * @param requestBody prompt and generation settings
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @return assistant response
     */
    @CrossOrigin
    @PostMapping(value = "/turns/{turnId}/completion", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postCompletions(@RequestBody final ChatRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        final LlamaCppService backend = requireBackend();
        return turns.complete(turnId, onPiece -> backend.generate(requestBody, onPiece));
    }

    /**
     * @param requestBody prompt for the dedicated summary model
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @return summary of the selected messages
     */
    @CrossOrigin
    @PostMapping(value = "/turns/{turnId}/summary", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postSummary(@RequestBody final SummaryRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        return turns.run(turnId, "summary", 0, () -> requireBackend().summarize(requestBody));
    }

    /**
     * @param id browser turn ID
     * @return current completion preview
     */
    @CrossOrigin
    @GetMapping("/turns/{id}/preview")
    public ResponseEntity<ChatTurnPreview> getTurnPreview(@PathVariable final UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(turns.preview(id));
    }

    /**
     * Returns token embeddings from the requested encoder model.
     *
     * @param requestBody request containing messages and context settings
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @param step index of this encoder call in the turn
     * @return JSON encoder result
     */
    @CrossOrigin
    @PostMapping(value = "/turns/{turnId}/encoders/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postEncoder(@RequestBody final ChatRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        return turns.run(turnId, "encoder", step,
                () -> requireBackend().encode(requestBody));
    }

    /**
     * Scores encoder embeddings with GoEmotion.
     *
     * @param requestBody request containing token-by-dimension embeddings
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @param step index of this classification in the turn
     * @return classifier scores as JSON
     * @throws ResponseStatusException when embeddings are missing
     */
    @CrossOrigin
    @PostMapping(value = "/turns/{turnId}/classifiers/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postClassifier(@RequestBody final ClassifierRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        if (requestBody.getEmbeddings() == null || requestBody.getEmbeddings().length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Embeddings are required");
        }
        return turns.run(turnId, "classifier", step,
                () -> requireBackend().classifyEmbeddings(requestBody.getEmbeddings()));
    }

    /**
     * Generates Parler audio from the last user message and the supplied
     * sampling and context parameters.
     *
     * @param requestBody request parameters containing the spoken text,
     * sampling settings, and optional T5 embeddings
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @param step index of this speech clip in the turn
     * @return generated audio as base64 encoded PCM
     */
    @CrossOrigin(exposedHeaders = HttpHeaders.RETRY_AFTER)
    @PostMapping(value = "/turns/{turnId}/speech-clips/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postTts(@RequestBody final TtsClipRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        return turns.runSpeech(turnId, step, requestBody.getTtsParams().concurrentContexts(),
                () -> requireBackend().generateTts(requestBody));
    }

    /**
     * @param requestBody generation settings for the clip
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the turn
     * @param step position of the clip
     */
    @CrossOrigin(exposedHeaders = HttpHeaders.RETRY_AFTER)
    @PostMapping("/turns/{turnId}/speech-clips/{step}/admission")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void admitTts(@RequestBody final TtsClipRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId, @PathVariable final int step) {
        turns.requireServer(serverId);
        turns.admitSpeech(turnId, step, requestBody.getTtsParams().concurrentContexts(),
                admitted -> requireBackend().generateTts(requestBody, admitted));
    }

    /**
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the turn
     * @param step position of the admitted clip
     * @return base64 PCM for the clip
     */
    @CrossOrigin
    @GetMapping(value = "/turns/{turnId}/speech-clips/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String getTts(@PathVariable final UUID turnId, @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        return turns.speechResult(turnId, step);
    }

    /**
     * @param requestBody ordered speech clips and shared conditioning
     * @param turnId resumable browser turn
     * @param serverId instance that owns the browser turn
     * @return one base64-encoded WAV for the reply
     */
    @CrossOrigin
    @PostMapping(value = "/turns/{turnId}/speech-stream", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postTtsStream(@RequestBody final TtsStreamRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        if (requestBody.chatParams() == null) {
            throw new IllegalArgumentException("Parler generation settings are required");
        }
        return turns.runSpeechStream(turnId, requestBody.ttsParams().concurrentContexts(),
                () -> requireBackend().generateTtsStream(requestBody, turnId, turns));
    }

    /**
     * @param id acknowledged browser turn
     */
    @CrossOrigin
    @DeleteMapping("/turns/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTurn(@PathVariable final UUID id) {
        turns.release(id);
    }

    /**
     * @param id browser turn to cancel
     * @param serverId instance that owns the turn
     */
    @CrossOrigin
    @DeleteMapping("/turns/{id}/generation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelTurn(@PathVariable final UUID id, @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        turns.cancel(id);
    }

    /**
     * Counts the tokens in a prompt on the requested model.
     *
     * @param requestBody prompt and model settings
     * @return prompt token count
     */
    @CrossOrigin
    @PostMapping("/token-count")
    public Integer postTokenCount(@RequestBody final ChatRequest requestBody) {
        return requireBackend().getTokenCount(requestBody);
    }

    /**
     * @return native inference backend, when enabled
     */
    private LlamaCppService requireBackend() {
        return llama.orElseThrow(()
                -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Inference is disabled"));
    }
}
