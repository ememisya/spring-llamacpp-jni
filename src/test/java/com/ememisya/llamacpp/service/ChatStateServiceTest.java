package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.model.ChatSummaryGroup;
import com.ememisya.llamacpp.model.ModelRegistration;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Checks saved-chat compatibility independently of database migrations. */
class ChatStateServiceTest {

    /** Saved state persistence. */
    private final ChatStateRepository states = mock(ChatStateRepository.class);

    /** Working model catalog. */
    private final ModelCatalogService catalog = mock(ModelCatalogService.class);

    /** Working chat flow. */
    private final ChatFlowService flow = mock(ChatFlowService.class);

    /** Service under test. */
    private final ChatStateService service = new ChatStateService(states, mock(ModelEntryRepository.class), catalog, flow);

    /** Older saved states without either feature configuration cannot be restored. */
    @Test
    void rejectsIncompleteLegacyStates() {
        final var legacy = new ChatState(LocalDateTime.now(), new ChatParams());
        when(states.findById(7L)).thenReturn(Optional.of(legacy));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.restore(7L))
                .getStatusCode());
        legacy.setFeatureSlots(new FeatureSlots(null, null, null));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.restore(7L))
                .getStatusCode());
    }

    /** Missing scratchpad text is normalized when sending a saved state to the browser. */
    @Test
    void describesAnUnassignedProfileWithEmptyNotes() {
        when(catalog.getFeatureSlots()).thenReturn(new FeatureSlots(null, null, null));
        when(catalog.list()).thenReturn(List.of());
        when(flow.list()).thenReturn(List.of());
        final var saved = service.save(new SaveChatStateRequest(null, new ChatParams(), List.of(), List.of(), null, null, List.of()));
        assertEquals("", saved.chatParams().getScratchPad());
    }

    /**
     * Collects invalid groups for a two-message transcript with a system prompt at index zero.
     *
     * @return groups with missing fields or unusable references
     */
    private static Stream<ChatSummaryGroup> invalidSummaries() {
        return Stream.of(null, new ChatSummaryGroup(null, List.of(1)), new ChatSummaryGroup(" ", List.of(1)),
                new ChatSummaryGroup("text", null), new ChatSummaryGroup("text", Collections.singletonList(null)),
                new ChatSummaryGroup("text", List.of(-1)), new ChatSummaryGroup("text", List.of(2)),
                new ChatSummaryGroup("text", List.of(1, 1)), new ChatSummaryGroup("text", List.of(0)));
    }

    /**
     * Invalid summary groups must fail before the saved state is written.
     *
     * @param group malformed group submitted by the client
     */
    @ParameterizedTest
    @MethodSource("invalidSummaries")
    void rejectsInvalidSummaryGroups(final ChatSummaryGroup group) {
        final var messages = List.of(new ChatMessage(ChatMessageRole.SYSTEM, "instructions"),
                new ChatMessage(ChatMessageRole.USER, "question"));
        final var request = new SaveChatStateRequest(null, new ChatParams(), messages,
                Collections.singletonList(group), null, null, List.of());
        assertThrows(IllegalArgumentException.class, () -> service.save(request));
        verifyNoInteractions(states);
    }

    /** A previous restore cannot claim an ID needed by another saved model. */
    @Test
    void reservesOriginalIdsBeforeRestoringMissingModels() {
        final var state = new ChatState(LocalDateTime.now(), new ChatParams());
        state.setFeatureSlots(new FeatureSlots(null, null, null));
        state.setChatFlow(new ChatFlow());
        state.addModelEntry(model(101L, 10L, ModelPurpose.BERT_ENCODER));
        state.addModelEntry(model(102L, 20L, ModelPurpose.CHAT));
        when(states.findById(7L)).thenReturn(Optional.of(state));

        // Registration 20 was once restored from 10, then saved in its own right.
        final var chat = model(20L, 10L, ModelPurpose.CHAT);
        when(catalog.list()).thenReturn(List.of(chat));
        when(catalog.save(isNull(), any())).thenReturn(model(30L, null, ModelPurpose.BERT_ENCODER));
        when(catalog.save(eq(20L), any())).thenReturn(chat);
        final var restored = service.restore(7L);
        assertEquals(List.of(30L, 20L), restored.modelEntries().stream().map(ModelRegistration::id).toList());
        assertEquals(20L, restored.modelEntryId());
    }

    /**
     * Creates a catalog entry with the IDs ordinarily populated by persistence and restore.
     *
     * @param id registration ID
     * @param source original working registration
     * @param purpose feature served by the model
     * @return registration with its own profile
     */
    private static ModelEntry model(final Long id, final Long source, final ModelPurpose purpose) {
        final var model = new ModelEntry(purpose.name(), "model.gguf", 0, purpose);
        ReflectionTestUtils.setField(model, "id", id);
        model.setSourceModelId(source);
        model.setDefaultChatParams(new ChatParams());
        return model;
    }
}
