package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.GeneratedImage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.service.ModelMemoryException;
import com.ememisya.llamacpp.service.SpeechCapacityException;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.ChatStateView;
import com.ememisya.llamacpp.model.SaveChatStateRequest;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import com.ememisya.llamacpp.model.SummaryRequest;
import com.ememisya.llamacpp.model.TtsStreamRequest;
import com.ememisya.llamacpp.model.TtsClipRequest;
import com.ememisya.llamacpp.model.TtsStreamClip;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import com.ememisya.llamacpp.model.ChatStateConfiguration;
import com.ememisya.llamacpp.model.FeatureSlotsRequest;
import com.ememisya.llamacpp.service.ChatStateService;
import com.ememisya.llamacpp.service.ChatTurnService;
import com.ememisya.llamacpp.service.ChatTurnWorkers;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.ememisya.llamacpp.service.ModelCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.mock.web.MockHttpSession;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc integration tests for {@link ChatController}.
 */
@WebMvcTest({ChatController.class, ChatStateController.class, FrontendConfigController.class})
@Import({ChatTurnWorkers.class, com.ememisya.llamacpp.session.MockWorkspaceScope.class})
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

    /** Instance identity supplied to active browser turns. */
    @Autowired
    private ChatTurnService turns;

    /** Client threads for requests that overlap in a single session. */
    private final ExecutorService clients = Executors.newFixedThreadPool(2);

    /** Browser session shared across requests, including concurrent reconnects. */
    private MockHttpSession session;

    /** Server identity read on the request thread before starting concurrent clients. */
    private UUID serverId;

    /**
     * Starts the session with the browser's normal settings request.
     *
     * @throws Exception if the settings cannot be read
     */
    @BeforeEach
    void connectBrowser() throws Exception {
        final var settings = mockMvc.perform(get("/v1/application-settings")).andExpect(status().isOk()).andReturn();
        session = (MockHttpSession) settings.getRequest().getSession(false);
        assertNotNull(session);
        final var config = objectMapper.readTree(settings.getResponse().getContentAsString());
        serverId = UUID.fromString(config.get("serverId").asText());
    }

    /** Releases cached turns as a servlet container would at the end of a session. */
    @AfterEach
    void disconnectBrowser() {
        clients.shutdownNow();
        if (session != null && !session.isInvalid()) {
            session.invalidate();
        }
    }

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
     * Posts the first step with the session and server identity established at bootstrap.
     *
     * @param url inference route
     * @return request for a new browser turn
     */
    private MockHttpServletRequestBuilder turnPost(final String url) {
        return turnPost(UUID.randomUUID(), url);
    }

    /**
     * Reuses the session and deployment identity for a specified turn.
     *
     * @param id browser turn ID
     * @param url inference route
     * @return request ready for a JSON payload
     */
    private MockHttpServletRequestBuilder turnPost(final UUID id, final String url) {
        return post("/v1/chat/turns/{id}/" + url, id).session(session).header("X-Chat-Server", serverId)
                .contentType(MediaType.APPLICATION_JSON);
    }

    /** @throws Exception if a reconnect fails to reuse the scene prompt */
    @Test
    void resumesScenePromptBeforeImage() throws Exception {
        final UUID turn = UUID.randomUUID();
        when(llamaCppService.generateScenePrompt(any())).thenReturn("A green hill");
        final String body = """
                {"messages":[{"role":"assistant","content":"We climbed the hill."}]}
                """;
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(turnPost(turn, "scene-prompt").content(body))
                    .andExpect(status().isOk()).andExpect(content().string("A green hill"));
        }
        verify(llamaCppService).generateScenePrompt(any(ScenePromptRequest.class));
        when(llamaCppService.generateImage(any(), any())).thenReturn(new GeneratedImage("iVBORw0KGgo=", "A green hill"));
        mockMvc.perform(turnPost(turn, "image").content("{\"prompt\":\"A green hill\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imagePng").value("iVBORw0KGgo="));
        mockMvc.perform(turnPost("scene-prompt").content("{\"messages\":[]}")).andExpect(status().isBadRequest());
    }

    /**
     * Retries reuse one image and never request a completion or speech clip.
     * @throws Exception if the image request fails
     */
    @Test
    void resumesImageTurn() throws Exception {
        final UUID turn = UUID.randomUUID();
        when(llamaCppService.generateImage(eq(new ImageRequest("blue sky", null, List.of(), false)), any())).thenReturn(new GeneratedImage("iVBORw0KGgo=", "blue sky at sunset"));
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(turnPost(turn, "image").content("{\"prompt\":\" blue sky \"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.imagePng").value("iVBORw0KGgo="))
                    .andExpect(jsonPath("$.prompt").value("blue sky at sunset"));
        }
        verify(llamaCppService).generateImage(eq(new ImageRequest("blue sky", null, List.of(), false)), any());
        final String progress = "/v1/chat/turns/{id}/image/progress";
        mockMvc.perform(get(progress, turn).session(session).header("X-Chat-Server", serverId))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.stage").value("COMPLETE"));
        mockMvc.perform(get(progress, turn).session(session).header("X-Chat-Server", UUID.randomUUID()))
                .andExpect(status().isGone());
        mockMvc.perform(turnPost("image").content("{\"prompt\":\" \"}")).andExpect(status().isBadRequest());
    }

    /** @throws Exception if the attachment mode is lost while decoding the JSON request */
    @Test
    void sendsSingleReferenceUnlessImageToImageIsSelected() throws Exception {
        for (final boolean initial : List.of(false, true)) {
            final var request = new ImageRequest("sky", null, List.of("photo"), initial);
            when(llamaCppService.generateImage(eq(request), any())).thenReturn(new GeneratedImage("iVBORw0KGgo=", "sky"));
            final String flag = initial ? ",\"imageToImage\":true" : "";
            mockMvc.perform(turnPost("image").content("{\"prompt\":\"sky\",\"references\":[\"photo\"]" + flag + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.imagePng").value("iVBORw0KGgo="));
            verify(llamaCppService).generateImage(eq(request), any());
        }
        mockMvc.perform(turnPost("image").content("{\"prompt\":\"sky\",\"imageToImage\":true}"))
                .andExpect(status().isBadRequest());
    }

    /**
     * Only trusted development origins may make credentialed requests to a turn.
     *
     * @throws Exception if the browser preflight fails
     */
    @Test
    void restrictsCredentialedTurnRequests() throws Exception {
        final String path = "/v1/chat/turns/" + UUID.randomUUID() + "/completion";
        mockMvc.perform(options(path).header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "X-Chat-Server, Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        mockMvc.perform(options(path).header("Origin", "https://other.example")
                .header("Access-Control-Request-Method", "POST")).andExpect(status().isForbidden());
    }

    /**
     * Checks that classification accepts a matrix and rejects missing embeddings.
     *
     * @throws Exception if a classification request fails
     */
    @Test
    void classifiesNonemptyEmbeddings() throws Exception {
        when(llamaCppService.classifyEmbeddings(any(float[][].class)))
                .thenReturn("{\"joy\":80.0}");
        for (final String body : List.of("{}", "{\"embeddings\":[]}")) {
            mockMvc.perform(turnPost("classifiers/0").content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Embeddings are required"));
        }
        mockMvc.perform(turnPost("classifiers/0").content("{\"embeddings\":[[1.0]]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.joy").value(80.0));
        mockMvc.perform(turnPost("classifiers/0").content("null"))
                .andExpect(status().isBadRequest());
    }

    /**
     * Checks the error details needed to correct invalid encoder and speech requests.
     *
     * @throws Exception if an inference error response cannot be read
     */
    @Test
    void returnsEncoderContextDetailsAndRejectsIncompleteStreamRequests() throws Exception {
        when(llamaCppService.encode(any(ChatRequest.class)))
                .thenThrow(new EncoderContextLimitException(350, 256, 512));
        mockMvc.perform(turnPost("encoders/0").content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.promptTokens").value(350))
                .andExpect(jsonPath("$.contextSize").value(256))
                .andExpect(jsonPath("$.modelContextSize").value(512));
        mockMvc.perform(turnPost("speech-stream").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Speech generation settings are required"));
    }

    /**
     * Cancels a turn before its first generation request arrives.
     *
     * @throws Exception if a cancel or preview request fails
     */
    @Test
    void cancelsTurnAndRejectsLateInference() throws Exception {
        final UUID id = UUID.randomUUID();
        mockMvc.perform(delete("/v1/chat/turns/{id}/generation", id).session(session)
                .header("X-Chat-Server", serverId))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/v1/chat/turns/{id}/preview", id).session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.complete").value(true));
        mockMvc.perform(turnPost(id, "completion").content("{}"))
                .andExpect(status().isConflict());
    }

    /**
     * Verifies a second browser cannot see, release or cancel the first browser's turn.
     *
     * @throws Exception if either session fails to complete its own request
     */
    @Test
    void isolatesIdenticalTurnIdsAcrossSessions() throws Exception {
        final String id = UUID.randomUUID().toString();
        final var other = new MockHttpSession();
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenReturn("original", "independent");
        try {
            assertEquals("original", completionForTurn(id));
            mockMvc.perform(get("/v1/chat/turns/{id}/preview", id).session(other))
                    .andExpect(jsonPath("$.text").value("")).andExpect(jsonPath("$.complete").value(false));
            mockMvc.perform(delete("/v1/chat/turns/{id}", id).session(other)).andExpect(status().isNoContent());
            mockMvc.perform(post("/v1/chat/turns/{id}/completion", id).session(other)
                    .header("X-Chat-Server", serverId).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(content().string("independent"));
            mockMvc.perform(delete("/v1/chat/turns/{id}/generation", id).session(other)
                    .header("X-Chat-Server", serverId)).andExpect(status().isNoContent());
            assertEquals("original", completionForTurn(id));
        } finally {
            other.invalidate();
        }
    }

    /**
     * Confirms servlet invalidation interrupts admitted work and leaves the shared pool usable.
     *
     * @throws Exception if the speech worker fails to stop
     */
    @Test
    void invalidatingTheSessionStopsItsSpeech() throws Exception {
        final var stopped = new CountDownLatch(1);
        when(llamaCppService.generateTts(any(TtsClipRequest.class), any(Runnable.class))).thenAnswer(call -> {
            call.getArgument(1, Runnable.class).run();
            try {
                return stopped.await(5, TimeUnit.SECONDS) ? "finished" : "timeout";
            } catch (final InterruptedException canceled) {
                stopped.countDown();
                throw canceled;
            }
        });
        mockMvc.perform(turnPost("speech-clips/0/admission").content("{}"))
                .andExpect(status().isNoContent());
        session.invalidate();
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        connectBrowser();
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenReturn("new reply");
        assertEquals("new reply", completionForTurn(UUID.randomUUID().toString()));
    }

    /** Token counting receives a stable error when native inference is disabled. */
    @Test
    void reportsDisabledInference() {
        final var disabled = new ChatController(Optional.empty(), turns);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> disabled.postTokenCount(mock(ChatRequest.class))).getStatusCode());
    }

    /** Registration commands are delegated to the loaded backend when enabled. */
    @Test
    void delegatesModelSelectionAndDeletionToTheBackend() {
        final var catalog = mock(ModelCatalogService.class);
        final var controller = new ModelEntryController(catalog, Optional.of(llamaCppService),
                new ObjectMapper(), mock(jakarta.validation.Validator.class));
        controller.postLoad(7L);
        controller.deleteModelEntry(7L);
        verify(llamaCppService).selectModel(7L);
        verify(llamaCppService).deleteModel(7L);
        verifyNoInteractions(catalog);
    }

    /**
     * Verifies the model identity and concurrency reported after an allocation failure.
     *
     * @throws Exception if allocation diagnostics cannot be read over HTTP
     */
    @Test
    void returnsModelSpecificMemoryDiagnostics() throws Exception {
        final var failure = mock(ModelMemoryException.class);
        when(failure.getModelId()).thenReturn(90L);
        when(failure.getModelLabel()).thenReturn("Parler");
        when(failure.getStage()).thenReturn(ModelMemoryException.Stage.CONTEXT);
        when(failure.getConcurrentSpeechContexts()).thenReturn(4);
        when(failure.getMessage()).thenReturn("Lower concurrent contexts");
        when(llamaCppService.generateTts(any())).thenThrow(failure);
        mockMvc.perform(turnPost("speech-clips/0").content("{}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("MODEL_OUT_OF_MEMORY"))
                .andExpect(jsonPath("$.modelLabel").value("Parler"))
                .andExpect(jsonPath("$.stage").value("CONTEXT"))
                .andExpect(jsonPath("$.concurrentSpeechContexts").value(4));
    }

    /** Missing or blank exception messages have readable fallbacks. */
    @Test
    void suppliesMissingErrorMessages() {
        final var errors = new ChatApiErrors();
        assertEquals(Map.of("message", "Native operation failed"),
                errors.handleNativeFailure(new IllegalStateException()).getBody());
        assertEquals(Map.of("message", "Invalid request"),
                errors.handleInvalidArgument(new IllegalArgumentException(" ")).getBody());
        assertEquals(Map.of("message", "409 CONFLICT"),
                errors.handleStatus(new ResponseStatusException(HttpStatus.CONFLICT, " ")).getBody());
        assertThrows(IllegalArgumentException.class, () -> new FrontendConfigController(" ", 0, 0, turns));
        assertThrows(IllegalArgumentException.class, () -> new FrontendConfigController("/v1/", -1, 0, turns));
    }

    /**
     * Tests successful retrieval of saved chat state identifiers by year.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("GET /v1/chat-states - Success")
    void testGetChatStateIdentifiers() throws Exception {
        List<ChatStateIdentifier> identifiers = Collections.emptyList();
        when(states.identifiers(2026)).thenReturn(identifiers);

        mockMvc.perform(get("/v1/chat-states").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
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
                .andExpect(status().isNoContent());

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
        when(states.save(any(SaveChatStateRequest.class))).thenReturn(new ChatStateView(1L, LocalDateTime.now(),
                null, settings, Map.of(), List.of(), null, List.of(message), List.of(), null, null, List.of()));

        mockMvc.perform(post("/v1/chat-states")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new SaveChatStateRequest(null, settings, List.of(message), List.of(), null, null, List.of()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.chatParams.scratchPad").value("New Entry ScratchPad"))
                .andExpect(jsonPath("$.messages[0].content").value("Hello model"));
    }

    /**
     * Checks that a restored selection reaches the native backend.
     *
     * @throws Exception if the restore request fails
     */
    @Test
    void resetsNativeSelectionAfterRestoringTheCatalog() throws Exception {
        final Long modelId = 47L;
        final ChatStateConfiguration configuration = new ChatStateConfiguration(
                new FeatureSlotsRequest(null, null, null, null, null, null, null, null, null, null,
                        null, null, null, null, null, null, null, null, null, null), List.of());
        when(states.restore(3L)).thenReturn(new ChatStateView(3L, LocalDateTime.now(), modelId,
                new ChatParams(), Map.of(), List.of(), configuration, List.of(), List.of(), null, null, List.of()));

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
    @DisplayName("POST chat turn completion - Triggers chat inference")
    void testCompletions() throws Exception {
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenReturn("I am doing well!");

        mockMvc.perform(turnPost("completion")
                .content("""
                        {"modelEntryId":47,"chatParams":{"contextSize":512,"uBatchSize":32,"topK":17},
                        "messages":[{"role":"user","content":"How are you?"}]}
                        """))
                .andExpect(status().isOk())
                .andExpect(content().string("I am doing well!"));

        verifyCompletionPrompt();
    }

    /** Verifies the selected model and sampling settings passed to the native backend. */
    private void verifyCompletionPrompt() {
        final var captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llamaCppService).generate(captor.capture(), any());
        ChatRequest request = captor.getValue();
        assertEquals(47L, request.getModelEntryId());
        assertEquals(512, request.getChatParams().getContextSize());
        assertEquals(32, request.getChatParams().getuBatchSize());
        assertEquals(17, request.getChatParams().getTopK());
        assertEquals("How are you?", request.getMessages().get(0).getContent());
    }

    /**
     * Checks both the summary model and the chat model to restore.
     *
     * @throws Exception if posting a summary request fails
     */
    @Test
    void receivesBothModelIdsForSummary() throws Exception {
        when(llamaCppService.summarize(any(SummaryRequest.class))).thenReturn("Conversation summary");

        mockMvc.perform(turnPost("summary")
                .content("""
                        {"modelEntryId":51,"chatModelId":47,"chatParams":{"contextSize":512},
                        "messages":[{"role":"user","content":"Earlier message"}]}
                        """))
                .andExpect(status().isOk())
                .andExpect(content().string("Conversation summary"));

        final ArgumentCaptor<SummaryRequest> captor = ArgumentCaptor.forClass(SummaryRequest.class);
        verify(llamaCppService).summarize(captor.capture());
        final SummaryRequest request = captor.getValue();
        assertEquals(51L, request.modelEntryId());
        assertEquals(47L, request.chatModelId());
        assertEquals(512, request.chatParams().getContextSize());
        assertEquals("Earlier message", request.messages().get(0).getContent());
    }

    /**
     * Exercises step identity across retries and acknowledgement.
     *
     * @throws Exception if a resumable request fails
     */
    @Test
    void reattachesToTheSameInferenceStepUntilTheTurnIsReleased() throws Exception {
        final String turn = UUID.randomUUID().toString();
        when(llamaCppService.generateTts(any(TtsClipRequest.class))).thenReturn("first clip", "second clip", "new clip");

        assertEquals("first clip", clipForTurn(turn, 0, "{}"));
        assertEquals("second clip", clipForTurn(turn, 1, "{}"));
        assertEquals("first clip", clipForTurn(turn, 0, "{}"));
        mockMvc.perform(delete("/v1/chat/turns/" + turn).session(session)).andExpect(status().isNoContent());
        assertEquals("new clip", clipForTurn(turn, 0, "{}"));
    }

    /**
     * Sends a speech request using the current browser's session.
     *
     * @param turn browser turn ID
     * @param index clip position
     * @param body serialized speech request
     * @return clip response
     * @throws Exception if synthesis fails
     */
    private String clipForTurn(final String turn, final int index, final String body) throws Exception {
        return mockMvc.perform(post("/v1/chat/turns/{id}/speech-clips/{index}", turn, index).session(session)
                .header("X-Chat-Server", serverId).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    /**
     * Rejects stale server identities before dispatching native inference.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    void refusesToStartInferenceForTurnsFromAnotherServer() throws Exception {
        final UUID previousServer = UUID.randomUUID();
        for (final String endpoint : List.of("completion", "encoders/0", "classifiers/0", "speech-clips/0", "speech-stream")) {
            mockMvc.perform(post("/v1/chat/turns/{id}/" + endpoint, UUID.randomUUID()).session(session)
                    .header("X-Chat-Server", previousServer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(endpoint.equals("speech-stream") ? "{}" : "{\"embeddings\":[[0.5]]}"))
                    .andExpect(status().isGone());
        }
        mockMvc.perform(post("/v1/chat/turns/{id}/completion", UUID.randomUUID()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(llamaCppService);
    }

    /**
     * Confirms distinct speech steps run concurrently in the same HTTP session.
     *
     * @throws Exception if a speech request or its reattachment fails
     */
    @Test
    void runsSeparateSpeechStepsTogether() throws Exception {
        final String turn = UUID.randomUUID().toString();
        final CountDownLatch started = new CountDownLatch(2);
        final CountDownLatch finish = new CountDownLatch(1);
        blockSpeech(started, finish);
        try {
            final var first = clients.submit(() -> clipForTurn(turn, 0, speechPrompt("first clip")));
            final var second = clients.submit(() -> clipForTurn(turn, 1, speechPrompt("second clip")));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            finish.countDown();
            assertEquals("first clip", first.get(5, TimeUnit.SECONDS));
            assertEquals("second clip", second.get(5, TimeUnit.SECONDS));
            assertEquals("second clip", clipForTurn(turn, 1, "{}"));
            verify(llamaCppService, times(2)).generateTts(any(TtsClipRequest.class));
        } finally {
            finish.countDown();
        }
    }

    /**
     * Holds both speech workers until the test has observed concurrent generation.
     *
     * @param started worker start signals
     * @param finish permission to finish
     */
    private void blockSpeech(final CountDownLatch started, final CountDownLatch finish) {
        when(llamaCppService.generateTts(any(TtsClipRequest.class))).thenAnswer(invocation -> {
            final TtsClipRequest request = invocation.getArgument(0);
            assertEquals(2, request.getTtsParams().concurrentContexts());
            started.countDown();
            assertTrue(finish.await(5, TimeUnit.SECONDS));
            return request.getMessages().get(0).getContent();
        });
    }

    /**
     * Builds a request for one of two concurrent clips.
     *
     * @param text spoken text
     * @return JSON request body
     */
    private static String speechPrompt(final String text) {
        return """
                {"ttsParams":{"concurrentContexts":2,"streamGeneration":false,"repeatPenalty":1},
                "messages":[{"role":"user","content":"%s"}]}
                """.formatted(text);
    }

    /**
     * Retries a refused clip once a speech context becomes available.
     *
     * @throws Exception if the clip cannot be retried after a capacity response
     */
    @Test
    void declinesBusyContextsWithoutCachingTheFailure() throws Exception {
        final UUID turn = UUID.randomUUID();
        when(llamaCppService.generateTts(any(TtsClipRequest.class)))
                .thenThrow(new SpeechCapacityException()).thenReturn("AQI=");
        final var request = turnPost(turn, "speech-clips/0").content("{}");
        mockMvc.perform(request)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("SPEECH_CAPACITY_REACHED"));
        mockMvc.perform(request).andExpect(status().isOk()).andExpect(content().string("AQI="));
        mockMvc.perform(request).andExpect(status().isOk()).andExpect(content().string("AQI="));
        verify(llamaCppService, times(2)).generateTts(any(TtsClipRequest.class));
    }

    /**
     * Confirms a client can rejoin admitted speech before audio is ready.
     *
     * @throws Exception if admission or result retrieval fails
     */
    @Test
    void acknowledgesAdmissionBeforeAudioAndLetsRefusedClipsRetry() throws Exception {
        final UUID turn = UUID.randomUUID();
        final CountDownLatch finishAudio = new CountDownLatch(1);
        deferAdmittedAudio(finishAudio);
        final var admission = turnPost(turn, "speech-clips/0/admission").content("{}");
        try {
            mockMvc.perform(admission)
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("SPEECH_CAPACITY_REACHED"));
            mockMvc.perform(admission).andExpect(status().isNoContent());
            mockMvc.perform(admission).andExpect(status().isNoContent());
        } finally {
            finishAudio.countDown();
        }
        mockMvc.perform(get("/v1/chat/turns/{id}/speech-clips/0", turn).session(session)
                .header("X-Chat-Server", serverId))
                .andExpect(status().isOk()).andExpect(content().string("AQI="));
        verify(llamaCppService, times(2)).generateTts(any(TtsClipRequest.class), any(Runnable.class));
    }

    /**
     * Rejects the first attempt and holds the successful retry open after admission.
     *
     * @param finishAudio signal to publish the final clip
     */
    private void deferAdmittedAudio(final CountDownLatch finishAudio) {
        when(llamaCppService.generateTts(any(TtsClipRequest.class), any(Runnable.class)))
                .thenThrow(new SpeechCapacityException())
                .thenAnswer(invocation -> {
                    invocation.getArgument(1, Runnable.class).run();
                    assertTrue(finishAudio.await(5, TimeUnit.SECONDS));
                    return "AQI=";
                });
    }

    /**
     * Verifies partial UTF-8 previews and deduplication across concurrent requests.
     *
     * @throws Exception if either client fails to receive the shared result
     */
    @Test
    void previewsCompleteCharactersAndLetsAnotherRequestJoinTheCompletion() throws Exception {
        final String turn = UUID.randomUUID().toString();
        final var preview = new PreviewSignals();
        final String reply = "One 😀 reply";
        publishInPieces(preview, reply);
        try {
            final var initial = clients.submit(() -> completionForTurn(turn));
            assertTrue(preview.started.await(5, TimeUnit.SECONDS));
            final var resumed = clients.submit(() -> completionForTurn(turn));
            verifyPartialPreviews(turn, preview);
            assertEquals(reply, initial.get(5, TimeUnit.SECONDS));
            assertEquals(reply, resumed.get(5, TimeUnit.SECONDS));
            verifyPreview(turn, reply, true);
            verify(llamaCppService).generate(any(ChatRequest.class), any());
        } finally {
            preview.unblock();
        }
    }

    /** Coordinates the two halves of a split UTF-8 character. */
    private static final class PreviewSignals {
        /** First half published. */
        private final CountDownLatch started = new CountDownLatch(1);
        /** Permission to publish the second half. */
        private final CountDownLatch nextPiece = new CountDownLatch(1);
        /** Both halves published. */
        private final CountDownLatch published = new CountDownLatch(1);
        /** Permission to complete the response. */
        private final CountDownLatch finish = new CountDownLatch(1);

        /** Releases a blocked worker after a failed assertion. */
        private void unblock() {
            nextPiece.countDown();
            finish.countDown();
        }
    }

    /**
     * Splits the emoji across consecutive token callbacks.
     *
     * @param preview worker synchronization
     * @param reply final generated text
     */
    private void publishInPieces(final PreviewSignals preview, final String reply) {
        final byte[] emoji = "😀".getBytes(StandardCharsets.UTF_8);
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenAnswer(invocation -> {
            final Consumer<byte[]> onPiece = invocation.getArgument(1);
            onPiece.accept("One ".getBytes(StandardCharsets.UTF_8));
            onPiece.accept(Arrays.copyOfRange(emoji, 0, 2));
            preview.started.countDown();
            assertTrue(preview.nextPiece.await(5, TimeUnit.SECONDS));
            onPiece.accept(Arrays.copyOfRange(emoji, 2, emoji.length));
            preview.published.countDown();
            assertTrue(preview.finish.await(5, TimeUnit.SECONDS));
            return reply;
        });
    }

    /**
     * Checks both snapshots while the worker is blocked at known token boundaries.
     *
     * @param turn browser turn ID
     * @param preview worker synchronization
     * @throws Exception if polling fails
     */
    private void verifyPartialPreviews(final String turn, final PreviewSignals preview) throws Exception {
        verifyPreview(turn, "One ", false);
        preview.nextPiece.countDown();
        assertTrue(preview.published.await(5, TimeUnit.SECONDS));
        verifyPreview(turn, "One 😀", false);
        preview.finish.countDown();
    }

    /**
     * Verifies the uncached preview seen by the browser.
     *
     * @param turn browser turn ID
     * @param text expected complete characters
     * @param complete whether generation has finished
     * @throws Exception if polling fails
     */
    private void verifyPreview(final String turn, final String text, final boolean complete) throws Exception {
        mockMvc.perform(get("/v1/chat/turns/{id}/preview", turn).session(session))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.text").value(text)).andExpect(jsonPath("$.complete").value(complete));
    }

    /**
     * Sends a completion request that can be resumed by another client.
     * @param turn browser turn identifier
     * @return completion text
     * @throws Exception if the request fails
     */
    private String completionForTurn(final String turn) throws Exception {
        return mockMvc.perform(post("/v1/chat/turns/{id}/completion", turn).session(session)
                .header("X-Chat-Server", serverId)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /**
     * Tests handling exception during chat completions.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST chat turn completion - Handles IllegalStateException")
    void testCompletionsException() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenThrow(new IllegalStateException("Failed"));

        mockMvc.perform(turnPost("completion")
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
    @DisplayName("POST chat turn encoders/0 - Success")
    void testEncoderSuccess() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.encode(any(ChatRequest.class)))
                .thenReturn("{\"result\":\"encoded\"}");

        mockMvc.perform(turnPost("encoders/0")
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"result\":\"encoded\"}"));

        verify(llamaCppService).encode(any(ChatRequest.class));
    }

    /**
     * Tests handling exception during encoder endpoint execution.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST chat turn encoders/0 - Handles IllegalStateException")
    void testEncoderException() throws Exception {
        ChatParams requestParams = new ChatParams();
        doThrow(new IllegalStateException("Error"))
                .when(llamaCppService).encode(any(ChatRequest.class));

        mockMvc.perform(turnPost("encoders/0")
                .content(objectMapper.writeValueAsString(requestParams)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Error"));
    }

    /**
     * Tests that speech prompts and embeddings are forwarded to the inference service.
     *
     * @throws Exception if perform operation fails
     */
    @Test
    @DisplayName("POST chat turn speech-clips/0 - Generates audio with optional embeddings")
    void testTtsSuccess() throws Exception {
        when(llamaCppService.generateTts(any(TtsClipRequest.class))).thenReturn("AQI=");

        mockMvc.perform(turnPost("speech-clips/0")
                .content("""
                        {"modelEntryId":83,"chatParams":{"contextSize":8192,"batchSize":256,
                        "uBatchSize":64},"ttsParams":{"concurrentContexts":1,"streamGeneration":false,"repeatPenalty":1.2},
                        "messages":[{"role":"user","content":"Speak this text."}],
                        "embeddings":[[0.25,0.75]]}
                        """))
                .andExpect(status().isOk())
                .andExpect(content().string("AQI="));

        verifySpeechPrompt();
    }

    /** Checks the optional T5 conditioning and the speech profile passed to Parler. */
    private void verifySpeechPrompt() {
        final var captor = ArgumentCaptor.forClass(TtsClipRequest.class);
        verify(llamaCppService).generateTts(captor.capture());
        final TtsClipRequest request = captor.getValue();
        assertEquals(83L, request.getModelEntryId());
        assertEquals(8192, request.getChatParams().getContextSize());
        assertEquals(256, request.getChatParams().getBatchSize());
        assertEquals(64, request.getChatParams().getuBatchSize());
        assertEquals(1, request.getTtsParams().concurrentContexts());
        assertEquals(1.2f, request.getTtsParams().repeatPenalty());
        assertEquals(0.75F, request.getEmbeddings()[0][1]);
    }

    /**
     * Checks stream replay and completed clip indexes against the same session.
     *
     * @throws Exception if the streamed request or its replay fails
     */
    @Test
    void rejoinsTheServerSideSpeechStream() throws Exception {
        final UUID turn = UUID.randomUUID();
        when(llamaCppService.generate(any(ChatRequest.class), any())).thenReturn("First sentence. Second sentence.");
        completionForTurn(turn.toString());
        when(llamaCppService.generateTtsStream(any(TtsStreamRequest.class), eq(turn), any(ChatTurnService.class)))
                .thenAnswer(call -> {
                    call.getArgument(2, ChatTurnService.class).runSpeechStreamClips(turn, 2, 1, clip -> "AQI=");
                    return "UklGRg==";
                });
        replayStream(turn);
        verifyStreamPlan(turn);
        mockMvc.perform(get("/v1/chat/turns/{id}/preview", turn).session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completedSpeechClips[0]").value(0))
                .andExpect(jsonPath("$.completedSpeechClips[1]").value(1));
        mockMvc.perform(delete("/v1/chat/turns/" + turn).session(session)).andExpect(status().isNoContent());
    }

    /**
     * Submits the same stream twice to simulate reconnecting.
     *
     * @param turn browser turn ID
     * @throws Exception if either request fails
     */
    private void replayStream(final UUID turn) throws Exception {
        final String payload = """
                {"modelEntryId":90,"chatParams":{"contextSize":512},"clips":[
                    {"text":"First clip.","embeddingIndex":0},{"text":"Second clip."}
                ],"embeddings":[[[0.5,0.6]]],
                "ttsParams":{"concurrentContexts":2,"streamGeneration":true,"repeatPenalty":1,"playSteps":96,"stride":8192}}
                """;
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(turnPost(turn, "speech-stream").content(payload))
                    .andExpect(status().isOk()).andExpect(content().string("UklGRg=="));
        }
    }

    /**
     * Checks the single stream plan delivered to the backend.
     *
     * @param turn browser turn ID
     */
    private void verifyStreamPlan(final UUID turn) {
        final var captured = ArgumentCaptor.forClass(TtsStreamRequest.class);
        verify(llamaCppService).generateTtsStream(captured.capture(), eq(turn), any(ChatTurnService.class));
        final TtsStreamRequest request = captured.getValue();
        assertEquals(512, request.chatParams().getContextSize());
        assertEquals(96, request.ttsParams().playSteps());
        assertEquals(8192, request.ttsParams().stride());
        assertEquals(List.of(new TtsStreamClip("First clip.", 0),
                new TtsStreamClip("Second clip.", null)), request.clips());
        assertEquals(0.5f, request.embeddings().get(0)[0][0]);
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
    @DisplayName("POST chat turn speech-clips/0 - Handles IllegalStateException")
    void testTtsException() throws Exception {
        ChatParams requestParams = new ChatParams();
        when(llamaCppService.generateTts(any(TtsClipRequest.class)))
                .thenThrow(new IllegalStateException("Failed"));

        mockMvc.perform(turnPost("speech-clips/0")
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
