package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelEntry.Purpose;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.model.ChatRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Checks chat model routing across speech and completion calls. */
class LlamaCppServiceTest {

    /** Model catalog returned to the service. */
    private final ModelCatalogService catalog = mock(ModelCatalogService.class);

    /** Records calls to the native model and context. */
    private final LlamaCpp bridge = mock(LlamaCpp.class);

    /** Backend under test. */
    private final LlamaCppService service = new LlamaCppService(catalog);

    /** Installs the bridge mock so the tests can verify which model receives the request. */
    @BeforeEach
    void replaceNativeBridge() {
        ReflectionTestUtils.setField(service, "llama", bridge);
    }

    /** Completes on the preferred chat model even when speech left Parler in memory. */
    @Test
    void restoresSelectedChatModelBeforeCompleting() {
        final ModelEntry firstChat = model(10L, Purpose.CHAT);
        final ModelEntry selectedChat = model(20L, Purpose.CHAT);
        final ModelEntry parler = model(90L, Purpose.TTS);
        when(catalog.requireModel(20L)).thenReturn(selectedChat);
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(catalog.list()).thenReturn(List.of(firstChat, selectedChat, parler));
        when(bridge.loadModel(selectedChat.getPath(), 0)).thenReturn(20L);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);

        service.selectModel(selectedChat.getId());
        final ChatRequest speech = prompt(parler.getId());
        speech.getChatParams().setContextSize(2048);
        speech.getChatParams().setMaxTokens(0);
        service.generateTts(speech);
        verify(bridge).generateChat(90L, speech.getChatParams(), speech.getMessages(), false, false, null);

        final ChatRequest request = prompt(parler.getId());
        final ChatParams settings = request.getChatParams();
        when(bridge.createContext(20L, settings.getContextSize(),
                settings.getBatchSize(), settings.getuBatchSize())).thenReturn(200L);
        when(bridge.generateChatWithContext(20L, 200L, settings,
                request.getMessages(), false, false, null)).thenReturn("Chat response");

        assertEquals("Chat response", service.generate(request, false));
        final var order = inOrder(bridge);
        order.verify(bridge).loadModel(parler.getPath(), 0);
        order.verify(bridge).freeModel(90L);
        order.verify(bridge).loadModel(selectedChat.getPath(), 0);
        order.verify(bridge).generateChatWithContext(20L, 200L, settings,
                request.getMessages(), false, false, null);
    }

    /** Reports that a chat model is needed when the catalog contains only speech models. */
    @Test
    void requiresChatModelForCompletion() {
        final ModelEntry parler = model(90L, Purpose.TTS);
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(catalog.list()).thenReturn(List.of(parler));

        final ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.generate(prompt(parler.getId()), false));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals("Add a chat model first", error.getReason());
        verifyNoInteractions(bridge);
    }

    /**
     * Creates a model fixture with a catalog ID.
     *
     * @param id model ID
     * @param purpose role assigned to the model
     * @return model fixture
     */
    private ModelEntry model(final Long id, final Purpose purpose) {
        final ModelEntry entry = new ModelEntry("Model " + id, "/models/" + id + ".gguf", 0, purpose);
        entry.setId(id);
        return entry;
    }

    /**
     * Creates a prompt addressed to a particular model.
     *
     * @param modelId model to use
     * @return prompt with default settings
     */
    private ChatRequest prompt(final Long modelId) {
        final ChatRequest request = new ChatRequest(new ChatParams(),
                List.of(new ChatMessage(ChatMessageRole.USER, "Hello")));
        request.setModelEntryId(modelId);
        return request;
    }
}
