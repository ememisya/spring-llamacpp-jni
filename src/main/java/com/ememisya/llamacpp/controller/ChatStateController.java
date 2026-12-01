package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.service.ChatStateService;
import com.ememisya.llamacpp.service.LlamaCppService;
import java.util.List;
import java.util.Optional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** REST resources for saved chat states. */
@RestController
@RequestMapping("/v1/chat-states")
@CrossOrigin
public class ChatStateController {

    /** Store for saved conversations. */
    private final ChatStateService states;

    /** Native inference backend when enabled. */
    private final Optional<LlamaCppService> llama;

    /** @param states saved state service
     * @param llama native inference backend */
    public ChatStateController(final ChatStateService states, final Optional<LlamaCppService> llama) {
        this.states = states;
        this.llama = llama;
    }

    /**
     * @param id state ID
     * @return saved chat state
     */
    @GetMapping("/{id}")
    public ChatStateView getChatState(@PathVariable final Long id) {
        return states.get(id);
    }

    /**
     * @param request conversation and settings to save
     * @return saved chat state
     */
    @PostMapping
    public ChatStateView postChatState(@RequestBody final SaveChatStateRequest request) {
        return states.save(request);
    }

    /** @param id state to restore
     * @return restored working configuration and transcript */
    @PostMapping("/{id}/restore")
    public ChatStateView postRestore(@PathVariable final Long id) {
        final ChatStateView restored = states.restore(id);
        if (restored.configuration() != null) {
            llama.ifPresent(backend -> backend.resetForRestore(restored.modelEntryId()));
        }
        return restored;
    }

    /** @param id state to delete */
    @DeleteMapping("/{id}")
    public void deleteChatState(@PathVariable final Long id) {
        states.delete(id);
    }

    /**
     * @param year selected year
     * @return identifiers of states saved that year
     */
    @GetMapping("/identifiers")
    public List<ChatStateIdentifier> getChatStateIdentifiers(@RequestParam final int year) {
        return states.identifiers(year);
    }
}
