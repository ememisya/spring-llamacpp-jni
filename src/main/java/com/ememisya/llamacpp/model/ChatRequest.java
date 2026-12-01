package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Inference request. Sampler fields retain their flat JSON representation. */
public class ChatRequest {

    /** Generation settings. */
    @JsonUnwrapped
    @JsonIgnoreProperties("modelEntryId")
    private ChatParams chatParams = new ChatParams();

    /** Optional model to use for this request. */
    private Long modelEntryId;

    /** Prompt messages in order. */
    private List<ChatMessage> messages = List.of();

    /** Optional T5 embeddings for Parler conditioning. */
    private float[][] embeddings;

    /** Creates an empty request with default sampler settings. */
    public ChatRequest() {
    }

    /**
     * Wraps an existing state for the legacy flat API.
     *
     * @param chatParams generation settings
     * @param messages state transcript
     */
    public ChatRequest(final ChatParams chatParams, final List<ChatMessage> messages) {
        this.chatParams = chatParams;
        this.messages = messages == null ? List.of() : messages;
        this.modelEntryId = chatParams.getModelEntryId();
    }

    /** @return generation settings */
    public ChatParams getChatParams() {
        return chatParams;
    }

    /** @return requested model ID, if supplied */
    public Long getModelEntryId() {
        return modelEntryId;
    }

    /** @param modelEntryId requested model ID */
    public void setModelEntryId(final Long modelEntryId) {
        this.modelEntryId = modelEntryId;
    }

    /** @return prompt messages in order */
    public List<ChatMessage> getMessages() {
        return messages;
    }

    /** @param messages prompt messages */
    public void setMessages(final List<ChatMessage> messages) {
        this.messages = messages == null ? List.of() : messages;
    }

    /** @return optional T5 embeddings */
    public float[][] getEmbeddings() {
        return embeddings;
    }

    /** @param embeddings optional T5 embeddings */
    public void setEmbeddings(final float[][] embeddings) {
        this.embeddings = embeddings;
    }
}
