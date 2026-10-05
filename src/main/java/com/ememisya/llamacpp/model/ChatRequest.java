package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Inference request with its model generation settings. */
public class ChatRequest {

    /** Generation settings. */
    private ChatParams chatParams = new ChatParams();

    /** Optional model to use for this request. */
    private Long modelEntryId;

    /** Prompt messages in order. */
    private List<ChatMessage> messages = List.of();

    /** Optional T5 embeddings for Parler conditioning. */
    private float[][] embeddings;

    /** Optional speech models to load together for this stage. */
    private SpeechModels speechModels;

    /** Whether the user approved truncating an oversized encoder input. */
    private boolean truncateEncoderInput;


    /** Creates an empty request with default sampler settings. */
    public ChatRequest() {
    }

    /** @return generation settings */
    public ChatParams getChatParams() {
        return chatParams;
    }

    /** @param chatParams optional generation settings supplied with the request */
    @JsonSetter(nulls = Nulls.SKIP)
    public void setChatParams(final ChatParams chatParams) {
        this.chatParams = chatParams;
    }

    /** @return requested model ID, if supplied */
    public @Nullable Long getModelEntryId() {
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
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public float[][] getEmbeddings() {
        return embeddings;
    }

    /** @param embeddings optional T5 embeddings */
    public void setEmbeddings(final float[][] embeddings) {
        this.embeddings = embeddings;
    }

    /** @return speech models to load with this request's model, if any */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable SpeechModels getSpeechModels() {
        return speechModels;
    }

    /** @param speechModels speech models to load together */
    public void setSpeechModels(final SpeechModels speechModels) {
        this.speechModels = speechModels;
    }

    /** @return whether the caller approved truncating an overflowing encoder prompt */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    public boolean isTruncateEncoderInput() {
        return truncateEncoderInput;
    }

    /** @param truncateEncoderInput encoder-specific overflow policy */
    public void setTruncateEncoderInput(final boolean truncateEncoderInput) {
        this.truncateEncoderInput = truncateEncoderInput;
    }
}
