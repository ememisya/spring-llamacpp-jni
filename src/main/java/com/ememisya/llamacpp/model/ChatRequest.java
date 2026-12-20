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

    /**
     * Reads the generation profile used for this inference call.
     *
     * @return generation settings
     */
    public ChatParams getChatParams() {
        return chatParams;
    }

    /**
     * Applies an explicit profile while allowing JSON null to keep the defaults.
     *
     * @param chatParams optional generation settings supplied with the request
     */
    @JsonSetter(nulls = Nulls.SKIP)
    public void setChatParams(final ChatParams chatParams) {
        this.chatParams = chatParams;
    }

    /**
     * Identifies the requested registration before any backend fallback.
     *
     * @return requested model ID, if supplied
     */
    public @Nullable Long getModelEntryId() {
        return modelEntryId;
    }

    /**
     * Selects the model for this inference call.
     *
     * @param modelEntryId requested model ID
     */
    public void setModelEntryId(final Long modelEntryId) {
        this.modelEntryId = modelEntryId;
    }

    /**
     * Reads the transcript in the order supplied to the model.
     *
     * @return prompt messages in order
     */
    public List<ChatMessage> getMessages() {
        return messages;
    }

    /**
     * Treats a missing prompt as an empty conversation.
     *
     * @param messages prompt messages
     */
    public void setMessages(final List<ChatMessage> messages) {
        this.messages = textMessages(messages);
    }

    /**
     * Keeps image turns out of text inference even for clients that submit a full transcript.
     * @param messages transcript entries
     * @return messages for the text model
     */
    static List<ChatMessage> textMessages(final List<ChatMessage> messages) {
        return messages == null ? List.of() : messages.stream().filter(message -> !message.hasImage()).toList();
    }

    /**
     * Reads the optional voice conditioning matrix.
     *
     * @return optional T5 embeddings
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public float[][] getEmbeddings() {
        return embeddings;
    }

    /**
     * Attaches T5 output for speech generation.
     *
     * @param embeddings optional T5 embeddings
     */
    public void setEmbeddings(final float[][] embeddings) {
        this.embeddings = embeddings;
    }

    /**
     * Lists companion models requested for the current inference stage.
     *
     * @return speech models to load with this request's model, if any
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable SpeechModels getSpeechModels() {
        return speechModels;
    }

    /**
     * Selects which companion weights to keep resident.
     *
     * @param speechModels speech models to load together
     */
    public void setSpeechModels(final SpeechModels speechModels) {
        this.speechModels = speechModels;
    }

    /**
     * Checks whether the caller permits loss of excess encoder tokens.
     *
     * @return whether the caller approved truncating an overflowing encoder prompt
     */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    public boolean isTruncateEncoderInput() {
        return truncateEncoderInput;
    }

    /**
     * Records the caller's decision for an oversized encoder prompt.
     *
     * @param truncateEncoderInput encoder-specific overflow policy
     */
    public void setTruncateEncoderInput(final boolean truncateEncoderInput) {
        this.truncateEncoderInput = truncateEncoderInput;
    }
}
