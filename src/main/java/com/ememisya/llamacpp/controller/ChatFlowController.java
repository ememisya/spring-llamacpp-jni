package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.service.ChatFlowService;
import com.ememisya.llamacpp.model.patch.OrderedRules;
import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.util.List;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints for editing the shared chat flow rules. */
@RestController
@RequestMapping("/v1/chat-flow")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class ChatFlowController extends AbstractPatchController {

    /** Chat flow rule storage. */
    private final ChatFlowService flow;

    /**
     * Connects the routing editor to the shared rule store.
     *
     * @param flow rule service
     * @param json HTTP JSON mapper
     * @param validator patch result validator
     */
    public ChatFlowController(final ChatFlowService flow, final ObjectMapper json, final Validator validator) {
        super(json, validator);
        this.flow = flow;
    }

    /**
     * Reads the rules in the order used to select the next chat model.
     *
     * @return saved rules in priority order
     */
    @GetMapping
    public OrderedRules<ChatFlowRuleSettings> getChatFlow() {
        // The rules array keeps the same JSON path for reads and edits.
        return new OrderedRules<>(flow.list());
    }

    /**
     * Edits the ordered rule list in one transaction.
     *
     * @param patch ordered routing rule changes
     * @return saved rules including their IDs
     */
    @PatchMapping(consumes = PatchOperation.MEDIA_TYPE)
    public OrderedRules<ChatFlowRuleSettings> patchChatFlow(@RequestBody final List<PatchOperation> patch) {
        // Resolve array indexes against the list locked by the service.
        return new OrderedRules<>(flow.patch(rules -> applyRulePatches(patch, rules, ChatFlowRuleSettings.class)));
    }
}
