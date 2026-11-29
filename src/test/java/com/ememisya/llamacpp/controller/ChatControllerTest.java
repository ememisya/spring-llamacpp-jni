package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatParamsLog;
import com.ememisya.llamacpp.model.ChatParamsLogIdentifierModel;
import com.ememisya.llamacpp.repository.ChatMessageRepository;
import com.ememisya.llamacpp.repository.ChatParamsLogRepository;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doNothing;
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
@WebMvcTest(ChatController.class)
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
     * Mocked repository for {@link ChatParamsLog} entities.
     */
    @MockitoBean
    private ChatParamsLogRepository chatParamsLogRepository;

    /**
     * Mocked repository for {@link ChatParams} entities.
     */
    @MockitoBean
    private ChatParamsRepository chatParamsRepository;

    /**
     * Mocked repository for {@link ChatMessage} entities.
     */
    @MockitoBean
    private ChatMessageRepository chatMessageRepository;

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

        ChatParamsLog log = new ChatParamsLog(LocalDateTime.now(), params);

        when(chatParamsLogRepository.findFirstByTimestampLessThanOrderByTimestampDesc(any(LocalDateTime.class)))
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
        when(chatParamsLogRepository.findFirstByTimestampLessThanOrderByTimestampDesc(any(LocalDateTime.class)))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/chat/last"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests successful retrieval of chat parameter log identifiers by year.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/chat-params-log-identifiers - Success")
    void testGetChatParamsLogIdentifierModels() throws Exception {
        List<ChatParamsLogIdentifierModel> identifiers = Collections.emptyList();
        when(chatParamsLogRepository.findByYear(2026)).thenReturn(identifiers);

        mockMvc.perform(get("/v1/chat/chat-params-log-identifiers").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    /**
     * Tests successful retrieval of a chat parameter log by ID.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/chat-params-log - Success")
    void testGetChatParamsLogSuccess() throws Exception {
        ChatParams params = new ChatParams();
        params.setScratchPad("Sample ScratchPad");
        ChatParamsLog log = new ChatParamsLog(LocalDateTime.now(), params);

        when(chatParamsLogRepository.findById(1L)).thenReturn(Optional.of(log));

        mockMvc.perform(get("/v1/chat/chat-params-log").param("id", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("Sample ScratchPad"));
    }

    /**
     * Tests 404 response when chat parameter log is not found by ID.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/chat-params-log - Not Found")
    void testGetChatParamsLogNotFound() throws Exception {
        when(chatParamsLogRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/chat/chat-params-log").param("id", "99"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests deletion of a saved chat parameter log entry.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("DELETE /v1/chat/chat-params-log - Success")
    void testDeleteChatParamsLogSuccess() throws Exception {
        ChatParamsLog log = new ChatParamsLog();
        when(chatParamsLogRepository.findById(1L)).thenReturn(Optional.of(log));
        doNothing().when(chatParamsLogRepository).delete(log);

        mockMvc.perform(delete("/v1/chat/chat-params-log").param("id", "1"))
                .andExpect(status().isOk());

        verify(chatParamsLogRepository).delete(log);
    }

    /**
     * Tests 404 response when deleting a non-existent chat parameter log.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("DELETE /v1/chat/chat-params-log - Not Found")
    void testDeleteChatParamsLogNotFound() throws Exception {
        when(chatParamsLogRepository.findById(99L)).thenReturn(Optional.empty());

        mockMvc.perform(delete("/v1/chat/chat-params-log").param("id", "99"))
                .andExpect(status().isNotFound());
    }

    /**
     * Tests reloading the model.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/reload-model - Success")
    void testReloadModel() throws Exception {
        doNothing().when(llamaCppService).freeModel();
        doNothing().when(llamaCppService).loadModel(any(Integer.class), any(Integer.class));

        mockMvc.perform(post("/v1/chat/reload-model")
                .param("modelIndex", "0"))
                .andExpect(status().isOk());

        verify(llamaCppService).freeModel();
        verify(llamaCppService).loadModel(0, 0);
    }

    /**
     * Tests retrieving the model slot.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/model-slot - Success")
    void testGetModelSlot() throws Exception {
        when(llamaCppService.getLoadedSlot()).thenReturn(2);

        mockMvc.perform(get("/v1/chat/model-slot"))
                .andExpect(status().isOk())
                .andExpect(content().string("2"));
    }

    /**
     * Tests getting the models list with labels and fallback paths.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/models-list - Success")
    void testGetModelsList() throws Exception {
        List<String> modelPaths = Arrays.asList("path/to/model1", "path/to/model2");
        List<String> modelLabels = Arrays.asList("Model One");

        when(llamaCppService.getModelPath()).thenReturn(modelPaths);
        when(llamaCppService.getModelLabel()).thenReturn(modelLabels);

        mockMvc.perform(get("/v1/chat/models-list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("Model One"))
                .andExpect(jsonPath("$[1]").value("#1"));
    }

    /**
     * Tests persisting new chat parameters and generating a log entry.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/chat-params-log - Saves parameters and messages")
    void testPostChatParamsLog() throws Exception {
        ChatParams requestParams = new ChatParams();
        requestParams.setScratchPad("New Entry ScratchPad");

        ChatMessage message = new ChatMessage(null, ChatMessageRole.USER, "Hello model");
        requestParams.getMessages().add(message);

        ChatMessage savedMessage = new ChatMessage(null, ChatMessageRole.USER, "Hello model");
        savedMessage.setId(10L);

        ChatParams savedParams = new ChatParams();
        savedParams.setScratchPad("New Entry ScratchPad");

        ChatParamsLog savedLog = new ChatParamsLog(LocalDateTime.now(), savedParams);

        when(chatMessageRepository.save(any(ChatMessage.class))).thenReturn(savedMessage);
        when(chatParamsRepository.save(any(ChatParams.class))).thenReturn(savedParams);
        when(chatParamsLogRepository.save(any(ChatParamsLog.class))).thenReturn(savedLog);

        mockMvc.perform(post("/v1/chat/chat-params-log")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("New Entry ScratchPad"));
    }

    /**
     * Tests generating completions using llama.cpp service.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/completions - Triggers chat inference")
    void testCompletions() throws Exception {
        ChatParams requestParams = new ChatParams();
        requestParams.setScratchPad("Prompt");
        requestParams.getMessages().add(new ChatMessage(requestParams, ChatMessageRole.USER, "How are you?"));

        when(llamaCppService.generate(any(ChatParams.class))).thenReturn("I am doing well!");

        mockMvc.perform(post("/v1/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("I am doing well!"));

        verify(llamaCppService).freeContext();
        verify(llamaCppService).initializeContext(
                requestParams.getContextSize(),
                requestParams.getBatchSize(),
                requestParams.getuBatchSize()
        );
        verify(llamaCppService).generate(any(ChatParams.class));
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
        when(llamaCppService.generate(any(ChatParams.class))).thenThrow(new IllegalStateException("Failed"));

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
        when(llamaCppService.encode(any(ChatParams.class), eq(false), eq(false), eq(false)))
                .thenReturn("{\"result\":\"encoded\"}");

        mockMvc.perform(post("/v1/chat/encoder")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"result\":\"encoded\"}"));

        verify(llamaCppService).encode(any(ChatParams.class), eq(false), eq(false), eq(false));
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
                .when(llamaCppService).encode(any(ChatParams.class), eq(false), eq(false), eq(false));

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
        when(llamaCppService.encode(any(ChatParams.class), eq(false), eq(true), eq(true)))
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
     * Tests Parler TTS generation, context-size clamping, batching, and embeddings.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/tts - Generates audio with optional embeddings")
    void testTtsSuccess() throws Exception {
        ChatParams requestParams = new ChatParams();
        requestParams.setContextSize(8192);
        requestParams.setBatchSize(256);
        requestParams.setuBatchSize(64);
        requestParams.setEmbeddings(new float[][]{{0.25F, 0.75F}});
        when(llamaCppService.generateTts(
                any(ChatParams.class), nullable(float[][].class)))
                .thenReturn("AQI=");

        mockMvc.perform(post("/v1/chat/tts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("AQI="));

        ArgumentCaptor<ChatParams> paramsCaptor
                = ArgumentCaptor.forClass(ChatParams.class);
        verify(llamaCppService).freeContext();
        verify(llamaCppService).generateTts(
                paramsCaptor.capture(), any(float[][].class));
        assertEquals(4096, paramsCaptor.getValue().getContextSize());
        assertEquals(256, paramsCaptor.getValue().getBatchSize());
        assertEquals(64, paramsCaptor.getValue().getuBatchSize());
        assertEquals(0.75F,
                paramsCaptor.getValue().getEmbeddings()[0][1]);
    }

    /**
     * Tests that the legacy TTS path delegates to the same handler as /tts.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/tts-default - Alias for TTS generation")
    void testTtsDefaultAlias() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.generateTts(
                any(ChatParams.class), nullable(float[][].class)))
                .thenReturn("AQI=");

        mockMvc.perform(post("/v1/chat/tts-default")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("AQI="));

        verify(llamaCppService).generateTts(
                any(ChatParams.class), nullable(float[][].class));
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
        when(llamaCppService.generateTts(
                any(ChatParams.class), nullable(float[][].class)))
                .thenThrow(new IllegalStateException("Failed"));

        mockMvc.perform(post("/v1/chat/tts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Failed"));
    }

    /**
     * Tests retrieval of frontend application settings and feature slots.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat/application-config - Success")
    void testGetApplicationConfig() throws Exception {
        LlamaCppService.FeatureSlots featureSlots
                = new LlamaCppService.FeatureSlots();
        featureSlots.setBertEncoderSlot(0);
        featureSlots.setT5EncoderSlot(1);
        featureSlots.setTtsModelSlot(2);
        when(llamaCppService.getFeatureSlots()).thenReturn(featureSlots);
        when(llamaCppService.getTtsDescription())
                .thenReturn("Thomas speaks in a ${emotion} tone.");
        LlamaCppService.TtsSettings ttsSettings
                = new Binder(new MapConfigurationPropertySource(Map.of(
                        "llama.tts-settings.batch-size", 256,
                        "llama.tts-settings.u-batch-size", 64)))
                        .bind("llama.tts-settings", Bindable.of(LlamaCppService.TtsSettings.class))
                        .get();
        ttsSettings.setContextLength(2048);
        ttsSettings.setTemperature(1.0f);
        ttsSettings.setTopK(50);
        ttsSettings.setMaxTokens(768);
        ttsSettings.setMinP(0.125f);
        ttsSettings.setRngSeed(42);
        when(llamaCppService.getTtsSettings()).thenReturn(ttsSettings);

        mockMvc.perform(get("/v1/chat/application-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.featureSlots.bertEncoderSlot").value(0))
                .andExpect(jsonPath("$.featureSlots.t5EncoderSlot").value(1))
                .andExpect(jsonPath("$.featureSlots.ttsModelSlot").value(2))
                .andExpect(jsonPath("$.ttsDescription")
                        .value("Thomas speaks in a ${emotion} tone."))
                .andExpect(jsonPath("$.ttsSettings.contextLength").value(2048))
                .andExpect(jsonPath("$.ttsSettings.batchSize").value(256))
                .andExpect(jsonPath("$.ttsSettings.uBatchSize").value(64))
                .andExpect(jsonPath("$.ttsSettings.temperature").value(1.0))
                .andExpect(jsonPath("$.ttsSettings.topK").value(50))
                .andExpect(jsonPath("$.ttsSettings.maxTokens").value(768))
                .andExpect(jsonPath("$.ttsSettings.minP").value(0.125))
                .andExpect(jsonPath("$.ttsSettings.rngSeed").value(42));

        verify(llamaCppService).getFeatureSlots();
        verify(llamaCppService).getTtsDescription();
        verify(llamaCppService).getTtsSettings();
    }

    /**
     * Tests token count endpoint when context is already initialized.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/token-count - Success when context initialized")
    void testGetTokenCountInitialized() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.isContextInitialized()).thenReturn(true);
        when(llamaCppService.getTokenCount(any(ChatParams.class))).thenReturn(42);

        mockMvc.perform(post("/v1/chat/token-count")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("42"));

        verify(llamaCppService).getTokenCount(any(ChatParams.class));
    }

    /**
     * Tests token count endpoint when context requires initialization.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST /v1/chat/token-count - Initializes context if uninitialized")
    void testGetTokenCountUninitialized() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.isContextInitialized()).thenReturn(false);
        when(llamaCppService.getTokenCount(any(ChatParams.class))).thenReturn(15);

        mockMvc.perform(post("/v1/chat/token-count")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("15"));

        verify(llamaCppService).initializeContext(
                requestParams.getContextSize(),
                requestParams.getBatchSize(),
                requestParams.getuBatchSize()
        );
        verify(llamaCppService).getTokenCount(any(ChatParams.class));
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
        when(llamaCppService.isContextInitialized()).thenThrow(new IllegalStateException("Error"));

        mockMvc.perform(post("/v1/chat/token-count")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Error"));
    }
}
