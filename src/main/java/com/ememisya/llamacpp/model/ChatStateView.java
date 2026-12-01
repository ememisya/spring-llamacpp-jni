package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * HTTP representation of a saved or restored state.
 *
 * @param id saved state identifier
 * @param timestamp time the state was saved
 * @param modelEntryId active model identifier
 * @param chatParams settings for the active model, or older unassigned settings
 * @param modelChatParams settings indexed by registration ID
 * @param modelEntries registrations captured by the state
 * @param configuration feature assignments and ordered routing rules
 * @param messages transcript in message order
 */
public record ChatStateView(Long id, LocalDateTime timestamp, Long modelEntryId, ChatParamsView chatParams,
        Map<Long, ChatParamsView> modelChatParams, List<ModelRegistration> modelEntries,
        ChatStateConfiguration configuration, List<ChatMessage> messages) {

    /**
     * Profile with the catalog identifier applicable to this response.
     *
     * @param settings generation settings
     * @param modelEntryId catalog identifier
     */
    public record ChatParamsView(@JsonUnwrapped @JsonIgnoreProperties("modelEntryId") ChatParams settings,
            Long modelEntryId) {
    }

    /**
     * Model registration with the catalog identity applicable to this response.
     *
     * @param id registration ID
     * @param label display label
     * @param path GGUF path
     * @param gpuLayers GPU offload setting
     * @param purpose registration role
     */
    public record ModelRegistration(Long id, String label, String path, int gpuLayers, String purpose) {
    }
}
