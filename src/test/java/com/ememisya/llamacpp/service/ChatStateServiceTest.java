package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Checks saved-chat compatibility independently of database migrations. */
class ChatStateServiceTest {

    /** Snapshot persistence. */
    private final ChatStateRepository states = mock(ChatStateRepository.class);

    /** Working model catalog. */
    private final ModelCatalogService catalog = mock(ModelCatalogService.class);

    /** Working chat flow. */
    private final ChatFlowService flow = mock(ChatFlowService.class);

    /** Service under test. */
    private final ChatStateService service = new ChatStateService(states, mock(ModelEntryRepository.class), catalog, flow);

    /** Older snapshots without either feature configuration cannot be restored. */
    @Test
    void rejectsIncompleteLegacySnapshots() {
        final var legacy = new ChatState(LocalDateTime.now(), new ChatParams());
        when(states.findById(7L)).thenReturn(Optional.of(legacy));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.restore(7L))
                .getStatusCode());
        legacy.setFeatureSlots(new FeatureSlots(null, null, null));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.restore(7L))
                .getStatusCode());
    }

    /** Missing scratchpad text is normalized when sending a snapshot to the browser. */
    @Test
    void describesAnUnassignedProfileWithEmptyNotes() {
        when(catalog.getFeatureSlots()).thenReturn(new FeatureSlots(null, null, null));
        when(catalog.list()).thenReturn(List.of());
        when(flow.list()).thenReturn(List.of());
        final var saved = service.save(new SaveChatStateRequest(null, new ChatParams(), List.of(), List.of()));
        assertEquals("", saved.chatParams().getScratchPad());
    }
}
