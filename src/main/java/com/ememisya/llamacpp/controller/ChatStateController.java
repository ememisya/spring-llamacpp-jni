package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateName;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.service.ChatStateService;
import com.ememisya.llamacpp.service.LlamaCppService;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REST resources for saved chat states. */
@RestController
@RequestMapping("/v1/chat-states")
@CrossOrigin
public class ChatStateController extends AbstractApplicationController {

    /** Store for saved conversations. */
    private final ChatStateService states;

    /**
     * Connects saved conversations to the optional native backend.
     *
     * @param states saved state service
     * @param llama native inference backend
     */
    public ChatStateController(final ChatStateService states, final Optional<LlamaCppService> llama) {
        super(llama);
        this.states = states;
    }

    /**
     * Captures the current conversation and its model configuration.
     *
     * @param request conversation and settings to save
     * @return saved chat state
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ChatStateView postChatState(@RequestBody final SaveChatStateRequest request) {
        // The saved state owns its model copies so later catalog edits cannot change it.
        return states.save(request);
    }

    /**
     * Restores a saved state and resets the loaded model selection.
     *
     * @param id state to restore
     * @return restored working configuration and transcript
     */
    @PostMapping("/{id}/restore")
    public ChatStateView postRestore(@PathVariable final Long id) {
        // Only reset native weights after the database restore has succeeded.
        final ChatStateView restored = states.restore(id);
        llama.ifPresent(backend -> backend.resetForRestore(restored.modelEntryId()));
        return restored;
    }

    /**
     * @param id state to name
     * @param request replacement name
     */
    @PutMapping("/{id}/name")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void putStateName(@PathVariable final Long id, @RequestBody final ChatStateName request) {
        states.rename(id, request.name());
    }

    /**
     * Removes a saved conversation and its private configuration.
     *
     * @param id state to delete
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteChatState(@PathVariable final Long id) {
        // The saved graph can be removed independently of the working catalog.
        states.delete(id);
    }

    /**
     * Lists saved states without loading their full transcripts.
     *
     * @param year selected year or null for all years
     * @return saved state metadata
     */
    @GetMapping
    public List<ChatStateIdentifier> getChatStateIdentifiers(
            @RequestParam(required = false) final Integer year) {
        return states.identifiers(year);
    }
}
