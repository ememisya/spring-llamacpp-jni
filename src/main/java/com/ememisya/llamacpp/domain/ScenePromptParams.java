package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Lob;

/**
 * Instructions owned by a scene prompt registration.
 *
 * @param systemMessage system template, or an empty string to omit it
 * @param imagePromptGenerationMessage final instruction following the conversation
 */
@Embeddable
public record ScenePromptParams(
        @Patchable @Lob @Column(name = "scene_prompt_system_message") String systemMessage,
        @Patchable @Lob @Column(name = "scene_prompt_generation_message") String imagePromptGenerationMessage) {

    /** Substituted with the active chat model's system message for each turn. */
    public static final String CHAT_SYSTEM_PLACEHOLDER = "${chatModelSystemMessage}";

    /** Default instruction when the generation message is cleared. */
    private static final String INSTRUCTION = "Describe the current scene in the form of a detailed image generation prompt.";

    /** Defaults for a new scene prompt registration. */
    public static final ScenePromptParams DEFAULTS = new ScenePromptParams(CHAT_SYSTEM_PLACEHOLDER, INSTRUCTION);

    /** Preserve an explicitly empty system template and always supply a final instruction. */
    public ScenePromptParams {
        if (systemMessage == null) {
            systemMessage = CHAT_SYSTEM_PLACEHOLDER;
        }
        if (imagePromptGenerationMessage == null || imagePromptGenerationMessage.isBlank()) {
            imagePromptGenerationMessage = INSTRUCTION;
        }
    }
}
