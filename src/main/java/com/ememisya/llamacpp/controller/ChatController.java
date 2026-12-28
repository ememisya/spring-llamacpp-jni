package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.GeneratedImage;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ImageProgress;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.ScenePromptRequest;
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
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"},
        allowCredentials = "true", exposedHeaders = HttpHeaders.RETRY_AFTER)
public class ChatController extends AbstractApplicationController {

    /** Binds browser inference requests to the cache that owns their turn. */
    private static final String TURN_SERVER_HEADER = "X-Chat-Server";

    /**
     * Cached steps for reconnecting browsers.
     */
    private final ChatTurnService turns;

    /**
     * Connects inference endpoints to the requesting browser's turn cache.
     *
     * @param llama native inference backend, when enabled
     * @param turns resumable turn service
     */
    public ChatController(final Optional<LlamaCppService> llama, final ChatTurnService turns) {
        super(llama);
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
    @PostMapping(value = "/turns/{turnId}/completion", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postCompletions(@RequestBody final ChatRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        // Reject disabled inference before reserving a turn slot.
        final LlamaCppService backend = requireBackend();
        return turns.complete(turnId, onPiece -> backend.generate(requestBody, onPiece));
    }

    /**
     * Writes the image prompt once, even if the browser reconnects during Draw Scene.
     * @param requestBody current conversation
     * @param turnId browser turn identifier
     * @param serverId instance that owns the turn
     * @return image prompt before optional expansion
     */
    @PostMapping(value = "/turns/{turnId}/scene-prompt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postScenePrompt(@RequestBody final ScenePromptRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        final LlamaCppService backend = requireBackend();
        return turns.run(turnId, "scene-prompt", 0, () -> backend.generateScenePrompt(requestBody));
    }

    /**
     * Generates a single image, reusing the result on reconnect.
     *
     * @param requestBody prompt without conversation history
     * @param turnId browser turn identifier
     * @param serverId instance that owns the turn
     * @return base64 PNG and the final prompt
     */
    @PostMapping("/turns/{turnId}/image")
    public GeneratedImage postImage(@RequestBody final ImageRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        final LlamaCppService backend = requireBackend();
        return turns.image(turnId, progress -> backend.generateImage(requestBody, progress));
    }

    /**
     * Reports image progress independently of the long-running image request.
     * @param turnId browser turn identifier
     * @param serverId instance that owns the turn
     * @return current stage and denoising step
     */
    @GetMapping("/turns/{turnId}/image/progress")
    public ResponseEntity<ImageProgress> getImageProgress(@PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(turns.imageProgress(turnId));
    }

    /**
     * Generates a single resumable summary for a turn.
     *
     * @param requestBody prompt for the dedicated summary model
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @return summary of the selected messages
     */
    @PostMapping(value = "/turns/{turnId}/summary", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postSummary(@RequestBody final SummaryRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        // The browser can replay the same summary request after reconnecting.
        return turns.run(turnId, "summary", 0, () -> requireBackend().summarize(requestBody));
    }

    /**
     * Returns a snapshot of generation progress without waiting for inference.
     *
     * @param id browser turn ID
     * @return current completion preview
     */
    @GetMapping("/turns/{id}/preview")
    public ResponseEntity<ChatTurnPreview> getTurnPreview(@PathVariable final UUID id) {
        // A browser poll must see the latest token bytes.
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
    @PostMapping(value = "/turns/{turnId}/encoders/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postEncoder(@RequestBody final ChatRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        // Separate encoder calls in the same reply can have different prompts.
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
    @PostMapping(value = "/turns/{turnId}/classifiers/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postClassifier(@RequestBody final ClassifierRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        // Reject incomplete input before a failed result can enter the step cache.
        if (requestBody.getEmbeddings() == null || requestBody.getEmbeddings().length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Embeddings are required");
        }
        return turns.run(turnId, "classifier", step,
                () -> requireBackend().classifyEmbeddings(requestBody.getEmbeddings()));
    }

    /**
     * Generates speech from the last user message and the supplied
     * sampling and context parameters.
     *
     * @param requestBody request parameters containing the spoken text,
     * sampling settings, and optional T5 embeddings
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the browser turn
     * @param step index of this speech clip in the turn
     * @return generated audio as base64 encoded PCM
     */
    @PostMapping(value = "/turns/{turnId}/speech-clips/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postTts(@RequestBody final TtsClipRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        // A lower context count can make a failed allocation eligible for retry.
        return turns.runSpeech(turnId, step, requestBody.getTtsParams().concurrentContexts(),
                () -> requireBackend().generateTts(requestBody));
    }

    /**
     * Acknowledges a speech clip as soon as it acquires a context.
     *
     * @param requestBody generation settings for the clip
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the turn
     * @param step position of the clip
     */
    @PostMapping("/turns/{turnId}/speech-clips/{step}/admission")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void admitTts(@RequestBody final TtsClipRequest requestBody, @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId, @PathVariable final int step) {
        turns.requireServer(serverId);
        // Admission lets the browser dispatch the next clip while this one renders.
        turns.admitSpeech(turnId, step, requestBody.getTtsParams().concurrentContexts(),
                admitted -> requireBackend().generateTts(requestBody, admitted));
    }

    /**
     * Waits for audio from a previously admitted clip.
     *
     * @param turnId resumable turn identifier
     * @param serverId instance that owns the turn
     * @param step position of the admitted clip
     * @return base64 PCM for the clip
     */
    @GetMapping(value = "/turns/{turnId}/speech-clips/{step}", produces = MediaType.TEXT_PLAIN_VALUE)
    public String getTts(@PathVariable final UUID turnId, @RequestHeader(TURN_SERVER_HEADER) final UUID serverId,
            @PathVariable final int step) {
        turns.requireServer(serverId);
        // Retrieval must never start a missing clip.
        return turns.speechResult(turnId, step);
    }

    /**
     * Combines the ordered clips for a reply into one WAV file.
     *
     * @param requestBody ordered speech clips and shared conditioning
     * @param turnId resumable browser turn
     * @param serverId instance that owns the browser turn
     * @return one base64-encoded WAV for the reply
     */
    @PostMapping(value = "/turns/{turnId}/speech-stream", produces = MediaType.TEXT_PLAIN_VALUE)
    public String postTtsStream(@RequestBody final TtsStreamRequest requestBody,
            @PathVariable final UUID turnId,
            @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        if (requestBody.chatParams() == null) {
            throw new IllegalArgumentException("Speech generation settings are required");
        }
        // Nested workers need the concrete session after the HTTP request disconnects.
        return turns.runSpeechStream(turnId, requestBody.ttsParams().concurrentContexts(),
                session -> requireBackend().generateTtsStream(requestBody, turnId, session));
    }

    /**
     * Releases completed results after the browser records the reply.
     *
     * @param id acknowledged browser turn
     */
    @DeleteMapping("/turns/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTurn(@PathVariable final UUID id) {
        // An early acknowledgement leaves unfinished work available for reconnection.
        turns.release(id);
    }

    /**
     * Stops generation and rejects outstanding requests for the canceled turn.
     *
     * @param id browser turn to cancel
     * @param serverId instance that owns the turn
     */
    @DeleteMapping("/turns/{id}/generation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelTurn(@PathVariable final UUID id, @RequestHeader(TURN_SERVER_HEADER) final UUID serverId) {
        turns.requireServer(serverId);
        // The session retains the cancellation for requests still in transit.
        turns.cancel(id);
    }

    /**
     * Counts the tokens in a prompt on the requested model.
     *
     * @param requestBody prompt and model settings
     * @return prompt token count
     */
    @CrossOrigin(origins = "*", allowCredentials = "false")
    @PostMapping("/token-count")
    public Integer postTokenCount(@RequestBody final ChatRequest requestBody) {
        // Prompt sizing runs independently of the resumable turn cache.
        return requireBackend().getTokenCount(requestBody);
    }
}
