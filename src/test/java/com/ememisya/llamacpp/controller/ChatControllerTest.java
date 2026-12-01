package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.ChatStateView.ChatParamsView;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateConfiguration;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.repository.ChatStateRepository;
import com.ememisya.llamacpp.service.ChatStateService;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc integration tests for {@link ChatController}.
 */
@WebMvcTest({ChatController.class, ChatStateController.class})
class ChatControllerTest {

    /**
     * MockMvc instance for performing HTTP requests.
     */
    @Autowired
    private MockMvc mockMvc;

    /**
     * Jackson Object Mapper for serializing and deserializing payloads.
     */
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * Mocked repository for {@link ChatState} entities.
     */
    @MockitoBean
    private ChatStateRepository chatStateRepository;

    /** State persistence service. */
    @MockitoBean
    private ChatStateService states;

    /**
     * Mocked service for interacting with native llama.cpp bindings.
     */
    @MockitoBean
    private LlamaCppService llamaCppService;

    /**
     * Default constructor required by Checkstyle.
     */
    ChatControllerTest() {
    }

    /**
     * Tests successful retrieval of the last log entry.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/last - Success")
    void testGetLastEntrySuccess() throws Exception {
        ChatParams params = new ChatParams();
        params.setScratchPad("Log test pad");

        ChatState log = new ChatState(LocalDateTime.now(), params);

        when(chatStateRepository.findFirstByTimestampLessThanOrderByTimestampDesc(any(LocalDateTime.class)))
                .thenReturn(Optional.of(log));

        mockMvc.perform(get("/v1/chat/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("Log test pad"));
    }

    /**
     * Tests 404 response when no previous log entry exists.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/last - Not Found")
    void testGetLastEntryNotFound() throws Exception {
        when(chatStateRepository.findFirstByTimestampLessThanOrderByTimestampDesc(any(LocalDateTime.class)))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/chat/last"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests successful retrieval of saved chat state identifiers by year.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat-states/identifiers - Success")
    void testGetChatStateIdentifiers() throws Exception {
        List<ChatStateIdentifier> identifiers = Collections.emptyList();
        when(states.identifiers(2026)).thenReturn(identifiers);

        mockMvc.perform(get("/v1/chat-states/identifiers").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    /**
     * Tests successful retrieval of a saved chat state by ID.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat-states/1 - Success")
    void testGetChatStateSuccess() throws Exception {
        ChatParams params = new ChatParams();
        params.setScratchPad("Sample ScratchPad");
        ChatState log = new ChatState(LocalDateTime.now(), params);

        when(states.get(1L)).thenReturn(new ChatStateView(1L, log.getTimestamp(), null,
                new ChatParamsView(params, null), Map.of(), List.of(), null, List.of()));

        mockMvc.perform(get("/v1/chat-states/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("Sample ScratchPad"));
    }

    /**
     * Tests 404 response when a saved chat state is not found by ID.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat-states/99 - Not Found")
    void testGetChatStateNotFound() throws Exception {
        when(states.get(99L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));

        mockMvc.perform(get("/v1/chat-states/99"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests deletion of a saved chat state.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("DELETE /v1/chat-states/1 - Success")
    void testDeleteChatStateSuccess() throws Exception {
        mockMvc.perform(delete("/v1/chat-states/1"))
                .andExpect(status().isOk());

        verify(states).delete(1L);
    }

    /**
     * Tests 404 response when deleting a non-existent chat state.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("DELETE /v1/chat-states/99 - Not Found")
    void testDeleteChatStateNotFound() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(states).delete(99L);

        mockMvc.perform(delete("/v1/chat-states/99"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests saving a chat state with its parameters and transcript.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat-states - Saves parameters and messages")
    void testPostChatState() throws Exception {
        ChatParams settings = new ChatParams();
        settings.setScratchPad("New Entry ScratchPad");
        ChatMessage message = new ChatMessage(ChatMessageRole.USER, "Hello model");
        ChatState savedLog = new ChatState(LocalDateTime.now(), settings);
        savedLog.getMessages().add(message);
        when(states.save(any(SaveChatStateRequest.class))).thenReturn(new ChatStateView(1L, savedLog.getTimestamp(),
                null, new ChatParamsView(settings, null), Map.of(), List.of(), null, List.of(message)));

        mockMvc.perform(post("/v1/chat-states")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new SaveChatStateRequest(null, settings, List.of(message)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("New Entry ScratchPad"))
                .andExpect(jsonPath("$.messages[0].content").value("Hello model"));
    }

    /** @throws Exception if the restore request fails */
    @Test
    void resetsNativeSelectionAfterRestoringTheCatalog() throws Exception {
        final Long modelId = 47L;
        final ChatStateConfiguration configuration = new ChatStateConfiguration(
                new FeatureSlotsRequest(null, null, null), List.of());
        when(states.restore(3L)).thenReturn(new ChatStateView(3L, LocalDateTime.now(), modelId,
                new ChatParamsView(new ChatParams(), modelId), Map.of(), List.of(), configuration, List.of()));

        mockMvc.perform(post("/v1/chat-states/3/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.modelEntryId").value(modelId));

        verify(llamaCppService).resetForRestore(modelId);
    }

    /**
     * Tests generating completions using llama.cpp service.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/completions - Triggers chat inference")
    void testCompletions() throws Exception {
        when(llamaCppService.generate(any(ChatRequest.class), eq(true))).thenReturn("I am doing well!");

        mockMvc.perform(post("/v1/chat/completions")
                .param("forceNewContext", "true")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"modelEntryId":47,"contextSize":512,"uBatchSize":32,"topK":17,
                        "messages":[{"role":"user","content":"How are you?"}]}
                        """))
                .andExpect(status().isOk())
                .andExpect(content().string("I am doing well!"));

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llamaCppService).generate(captor.capture(), eq(true));
        ChatRequest request = captor.getValue();
        assertEquals(47L, request.getModelEntryId());
        assertEquals(512, request.getChatParams().getContextSize());
        assertEquals(32, request.getChatParams().getuBatchSize());
        assertEquals(17, request.getChatParams().getTopK());
        assertEquals("How are you?", request.getMessages().get(0).getContent());
    }

    /**
     * Tests handling exception during chat completions.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/completions - Handles IllegalStateException")
    void testCompletionsException() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.generate(any(ChatRequest.class), eq(false))).thenThrow(new IllegalStateException("Failed"));

        mockMvc.perform(post("/v1/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Failed"));
    }

    /**
     * Tests encoder inference endpoint successfully.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/encoder - Success")
    void testEncoderSuccess() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.encode(any(ChatRequest.class), eq(false), eq(false), eq(false)))
                .thenReturn("{\"result\":\"encoded\"}");

        mockMvc.perform(post("/v1/chat/encoder")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"result\":\"encoded\"}"));

        verify(llamaCppService).encode(any(ChatRequest.class), eq(false), eq(false), eq(false));
    }

    /**
     * Tests handling exception during encoder endpoint execution.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/encoder - Handles IllegalStateException")
    void testEncoderException() throws Exception {
        ChatParams requestParams = new ChatParams();
        doThrow(new IllegalStateException("Error"))
                .when(llamaCppService).encode(any(ChatRequest.class), eq(false), eq(false), eq(false));

        mockMvc.perform(post("/v1/chat/encoder")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Error"));
    }

    /**
     * Confirms successful encoder text is not parsed as an error sentinel.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/encoder - Passes explicit decode to the service")
    void testEncoderWithDecode() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.encode(any(ChatRequest.class), eq(false), eq(true), eq(true)))
                .thenReturn("Error: Encoder inference failed");

        mockMvc.perform(post("/v1/chat/encoder")
                .param("decode", "true")
                .param("withEmbeddings", "true")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("Error: Encoder inference failed"));
    }

    /**
     * Tests that speech prompts and embeddings are forwarded to the inference service.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/tts - Generates audio with optional embeddings")
    void testTtsSuccess() throws Exception {
        when(llamaCppService.generateTts(any(ChatRequest.class))).thenReturn("AQI=");

        mockMvc.perform(post("/v1/chat/tts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"modelEntryId":83,"contextSize":8192,"batchSize":256,"uBatchSize":64,
                        "messages":[{"role":"user","content":"Speak this text."}],
                        "embeddings":[[0.25,0.75]]}
                        """))
                .andExpect(status().isOk())
                .andExpect(content().string("AQI="));

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llamaCppService).generateTts(captor.capture());
        ChatRequest request = captor.getValue();
        assertEquals(83L, request.getModelEntryId());
        assertEquals(8192, request.getChatParams().getContextSize());
        assertEquals(256, request.getChatParams().getBatchSize());
        assertEquals(64, request.getChatParams().getuBatchSize());
        assertEquals(0.75F, request.getEmbeddings()[0][1]);
    }

    /**
     * Ensures replaced inference, model catalog, and chat state URLs are no longer mapped.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    void rejectsReplacedRoutes() throws Exception {
        mockMvc.perform(post("/v1/chat/tts-default")).andExpect(status().isNotFound());
        mockMvc.perform(post("/v1/chat/reload-model")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/model-slot")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/models-list")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/states")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/chat-params-log")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/state-identifiers")).andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/chat/chat-params-log-identifiers")).andExpect(status().isNotFound());
    }

    /**
     * Tests that TTS runtime errors return their message with status 500.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/tts - Handles IllegalStateException")
    void testTtsException() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.generateTts(any(ChatRequest.class)))
                .thenThrow(new IllegalStateException("Failed"));

        mockMvc.perform(post("/v1/chat/tts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Failed"));
    }

    /**
     * Tests that token counting delegates to the inference service.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/token-count - Success when context initialized")
    void testGetTokenCount() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.getTokenCount(any(ChatRequest.class))).thenReturn(42);

        mockMvc.perform(post("/v1/chat/token-count")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("42"));

        verify(llamaCppService).getTokenCount(any(ChatRequest.class));
    }

    /**
     * Tests token count endpoint handling IllegalStateException.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/token-count - Handles IllegalStateException")
    void testGetTokenCountException() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.getTokenCount(any(ChatRequest.class))).thenThrow(new IllegalStateException("Error"));

        mockMvc.perform(post("/v1/chat/token-count")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Error"));
    }
}
