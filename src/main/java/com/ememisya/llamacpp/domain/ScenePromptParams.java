package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Scene prompt instructions shared by model registrations. */
@Entity
@Table(name = "scene_prompt_params")
@Immutable
public class ScenePromptParams extends SharedEntity {

    /** System template, or an empty string to omit it. */
    @Patchable
    @Lob
    @Column(name = "scene_prompt_system_message")
    private String systemMessage;

    /** Final instruction following the conversation. */
    @Patchable
    @Lob
    @Column(name = "scene_prompt_generation_message")
    private String imagePromptGenerationMessage;

    /** Substituted with the active chat model's system message for each turn. */
    public static final String CHAT_SYSTEM_PLACEHOLDER = "${chatModelSystemMessage}";

    /** Default instruction when the generation message is cleared. */
    private static final String INSTRUCTION = "Describe the current scene in the form of a detailed image generation prompt.";

    /** @return a new profile with the default settings */
    public static ScenePromptParams defaults() {
        return new ScenePromptParams(CHAT_SYSTEM_PLACEHOLDER, INSTRUCTION);
    }

    /** Constructor for JPA. */
    protected ScenePromptParams() {
    }

    /**
     * @param systemMessage system template, or an empty string to omit it
     * @param imagePromptGenerationMessage final instruction following the conversation
     */
    @JsonCreator
    public ScenePromptParams(
            @JsonProperty("systemMessage") final String systemMessage,
            @JsonProperty("imagePromptGenerationMessage") final String imagePromptGenerationMessage) {
        this.systemMessage = systemMessage == null ? CHAT_SYSTEM_PLACEHOLDER : systemMessage;
        this.imagePromptGenerationMessage = imagePromptGenerationMessage == null || imagePromptGenerationMessage.isBlank()
                ? INSTRUCTION : imagePromptGenerationMessage;
    }

    /** @return system template, or an empty string to omit it */
    @JsonProperty("systemMessage")
    public String systemMessage() {
        return systemMessage;
    }

    /** @return final instruction following the conversation */
    @JsonProperty("imagePromptGenerationMessage")
    public String imagePromptGenerationMessage() {
        return imagePromptGenerationMessage;
    }
}
