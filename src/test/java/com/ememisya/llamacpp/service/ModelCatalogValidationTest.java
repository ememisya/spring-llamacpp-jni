package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.session.WorkspaceTest;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.model.ModelEntryRequest;
import com.ememisya.llamacpp.model.TtsDescriptionRuleSettings;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.repository.FeatureSlotsRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Verifies model registration input and independent profile updates. */
class ModelCatalogValidationTest extends WorkspaceTest {

    /** Catalog persistence. */
    private final ModelEntryRepository models = mock(ModelEntryRepository.class);

    /** Feature assignments cleared when a model changes role. */
    private final FeatureSlotsRepository slots = mock(FeatureSlotsRepository.class);

    /** Catalog under test. */
    private final ModelCatalogService catalog = new ModelCatalogService(models, slots, mock(ChatParamsRepository.class));

    /** @return invalid registrations covering each independent constraint */
    private static Stream<ModelEntryRequest> invalidRegistrations() {
        return Stream.of(
                new ModelEntryRequest(null, "chat.gguf", 0, null),
                new ModelEntryRequest("  ", "chat.gguf", 0, null),
                new ModelEntryRequest("a".repeat(256), "chat.gguf", 0, null),
                new ModelEntryRequest("Chat", null, 0, null),
                new ModelEntryRequest("Chat", " ", 0, null),
                new ModelEntryRequest("Chat", "a".repeat(4097), 0, null),
                new ModelEntryRequest("Chat", "chat.gguf", -2, null));
    }

    /** @param request invalid model registration */
    @ParameterizedTest
    @MethodSource("invalidRegistrations")
    void rejectsInvalidRegistrationsWithoutWriting(final ModelEntryRequest request) {
        assertThrows(IllegalArgumentException.class, () -> catalog.save(null, request));
        verifyNoInteractions(models, slots);
    }

    /** New registrations default to GPU offload and a role change clears feature slots. */
    @Test
    void handlesDefaultAndChangedRoles() {
        when(models.save(any(ModelEntry.class))).thenAnswer(call -> call.getArgument(0));
        final ModelEntry entry = catalog.save(null, new ModelEntryRequest(" Chat ", " chat.gguf ", null, null));
        assertEquals("Chat", entry.getLabel());
        assertEquals("chat.gguf", entry.getPath());
        assertEquals(ModelPurpose.CHAT, entry.getPurpose());
        assertEquals(-1, entry.getGpuLayers());
        ReflectionTestUtils.setField(entry, "id", 5L);
        when(models.findForUpdateById(5L, "tester")).thenReturn(Optional.of(entry));
        catalog.save(5L, new ModelEntryRequest("Encoder", "encoder.gguf", 0, ModelPurpose.BERT_ENCODER));
        verify(slots).findByWorkspace("tester");
        assertEquals(ModelPurpose.BERT_ENCODER, entry.getPurpose());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> catalog.delete(8L))
                .getStatusCode());
    }

    /** The scene model uses chat loading defaults but is only selected through its slot. */
    @Test
    void keepsTheSceneModelSeparateFromChatSelection() {
        when(models.save(any(ModelEntry.class))).thenAnswer(call -> call.getArgument(0));
        final var scene = catalog.save(null, new ModelEntryRequest("Scene", "scene.gguf", null, ModelPurpose.SCENE_PROMPT));
        ReflectionTestUtils.setField(scene, "id", 5L);
        when(models.listWorkingModels("tester")).thenReturn(List.of(scene));
        assertEquals(-1, scene.getGpuLayers());
        assertNull(catalog.defaultModelId());
        assertNull(catalog.getFeatureSlots().getScenePromptModel());
    }

    /** Falls back to the first registration when no chat model is available. */
    @Test
    void picksTheFirstSpeechModelInAnEncoderOnlyCatalog() {
        assertNull(catalog.defaultModelId());
        final ModelEntry entry = locked(5L, ModelPurpose.BERT_ENCODER);
        when(models.listWorkingModels("tester")).thenReturn(List.of(entry));
        assertEquals(5L, catalog.defaultModelId());
    }

    /** Applies a change to an encoder profile with role-appropriate defaults. */
    @Test
    void createsMissingProfilesWithModelDefaults() {
        final ModelEntry encoder = locked(5L, ModelPurpose.T5_ENCODER);
        catalog.patchDefaults(5L, current -> {
            final var updated = new com.ememisya.llamacpp.domain.ChatParams(current);
            updated.setContextSize(768);
            return updated;
        });
        assertEquals(768, encoder.getDefaultChatParams().getContextSize());
        assertEquals(512, encoder.getDefaultChatParams().getBatchSize());
    }

    /** Rejects incomplete rules before replacing the active speech descriptions. */
    @Test
    void rejectsMissingSpeechRuleDescriptions() {
        locked(6L, ModelPurpose.TTS);
        assertThrows(IllegalArgumentException.class,
                () -> catalog.patchTtsDescriptionRules(6L, current -> Collections.singletonList(null)));
        for (final String description : new String[] {null, " "}) {
            assertThrows(IllegalArgumentException.class, () -> catalog.patchTtsDescriptionRules(
                    6L, current -> List.of(new TtsDescriptionRuleSettings(description, List.of()))));
        }
    }

    /**
     * @param id catalog ID
     * @param purpose role of the model
     * @return registered model with no saved profile
     */
    private ModelEntry locked(final long id, final ModelPurpose purpose) {
        final ModelEntry entry = new ModelEntry(purpose.name(), "model.gguf", 0, purpose);
        ReflectionTestUtils.setField(entry, "id", id);
        when(models.findForUpdateById(id, "tester")).thenReturn(Optional.of(entry));
        return entry;
    }

    /** The default chat selection should skip an encoder registered first. */
    @Test
    void prefersChatOverEarlierEncoder() {
        final var encoder = locked(5L, ModelPurpose.T5_ENCODER);
        final var chat = locked(6L, ModelPurpose.CHAT);
        when(models.listWorkingModels("tester")).thenReturn(List.of(encoder, chat));
        assertEquals(6L, catalog.defaultModelId());
    }

    /** A chat profile never accepts speech description rules. */
    @Test
    void rejectsSpeechRuleEditsForChatModels() {
        locked(5L, ModelPurpose.CHAT);
        assertThrows(IllegalArgumentException.class, () -> catalog.patchTtsDescriptionRules(5L, rules -> rules));
    }
}
