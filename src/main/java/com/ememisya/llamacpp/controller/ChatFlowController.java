package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.service.ChatFlowService;
import java.util.List;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints for editing the shared chat flow rules. */
@RestController
@RequestMapping("/v1/chat-flow")
@CrossOrigin(originPatterns = {"http://localhost:[*]", "http://127.0.0.1:[*]"})
public class ChatFlowController {

    /** Chat flow rule storage. */
    private final ChatFlowService flow;

    /** @param flow rule service */
    public ChatFlowController(final ChatFlowService flow) {
        this.flow = flow;
    }

    /** @return saved rules in priority order */
    @GetMapping
    public List<ChatFlowRuleSettings> getChatFlow() {
        return flow.list();
    }

    /**
     * Saves the edited list of rules and their priority.
     *
     * @param rules edited rules
     * @return saved rules including their IDs
     */
    @PutMapping
    public List<ChatFlowRuleSettings> putChatFlow(@RequestBody final List<ChatFlowRuleSettings> rules) {
        return flow.save(rules);
    }
}
