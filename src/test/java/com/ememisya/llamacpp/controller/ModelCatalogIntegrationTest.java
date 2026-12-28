package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.session.WorkspaceTest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.beans.factory.annotation.Qualifier;
import jakarta.servlet.Filter;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowEmotionConditionSettings;
import com.ememisya.llamacpp.model.ChatFlowJoin;
import com.ememisya.llamacpp.model.TtsDescriptionRuleSettings;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.service.ModelCatalogService;
import com.fasterxml.jackson.databind.JsonNode;
import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.JsonPathExpectationsHelper;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies the model catalog and saved states through HTTP and H2 together. */
@SpringBootTest(properties = {
    "llama.enabled=false",
    "spring.datasource.url=jdbc:h2:mem:model-catalog-integration",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.open-in-view=false"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ModelCatalogIntegrationTest extends WorkspaceTest {

    /** Resolves image pipelines in the same transaction boundaries as real requests. */
    @Autowired
    private ModelCatalogService catalog;

    /** HTTP test client. */
    private MockMvc mvc;

    /**
     * Use a named browser for every catalog request.
     * @param context application context
     * @param filter session access guard
     * @throws Exception on login failure
     */
    @BeforeEach
    void signIn(@Autowired final WebApplicationContext context,
            @Autowired @Qualifier("sessionAccess") final Filter filter) throws Exception {
        final var session = new MockHttpSession();
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filter)
                .defaultRequest(get("/").session(session)).build();
        mvc.perform(post("/v1/session").contentType("application/json").content("{\"username\":\"Tester\"}"))
                .andExpect(status().isOk());
    }

    /** Parses assigned database identifiers. */
    @Autowired
    private ObjectMapper json;

    /** Reads reusable parameters to verify cleanup after deletion. */
    @Autowired
    private ChatParamsRepository chatParams;

    /** Verifies how saved states and rules are stored. */
    @Autowired
    private JdbcTemplate jdbc;

    /**
     * Reproduces a partially populated FLUX record on catalog startup.
     *
     * @param output captured server logs
     * @throws Exception if the catalog requests cannot be performed
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsCatalogReadFailuresWithoutExposingDatabaseDetails(final CapturedOutput output) throws Exception {
        final long id = registerModel("FLUX.3", "flux3", "FLUX");
        jdbc.update("""
                update flux_params set flux_guidance_scale = null where id in (
                    select flux_params_id from model_entry_flux_params where model_entry_id = ?
                )
                """, id);
        for (final String path : List.of("/v1/model-entries", "/v1/model-entries/selection")) {
            mvc.perform(get(path).queryParam("q", "private-query"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().json("""
                            {"message":"Database operation failed. See the server logs for details."}
                            """));
            assertTrue(output.getAll().contains("Database operation failed for GET " + path));
        }
        assertTrue(output.getAll().contains("FluxParams"));
        assertTrue(output.getAll().contains("Caused by: java.lang.IllegalArgumentException"));
        assertFalse(output.getAll().contains("private-query"));
    }

    /** @throws Exception if the unchanged resources cannot be read */
    @Test
    void testOnlyPatchesDoNotWriteSettings() throws Exception {
        final long id = registerModel("Parler", "test-only-parler", "TTS");
        final String model = "/v1/model-entries/" + id;
        mvc.perform(patch(model).contentType(PatchOperation.MEDIA_TYPE).content("""
                [{"op":"test","path":"/label","value":"Parler"}]
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(patch(model + "/chat-params").contentType(PatchOperation.MEDIA_TYPE).content("""
                [{"op":"test","path":"/contextSize","value":4096}]
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.id").doesNotExist());
        mvc.perform(patch("/v1/feature-slots").contentType(PatchOperation.MEDIA_TYPE).content("[]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ttsModelId").value(id));
        for (final String rules : List.of(model + "/tts-description-rules", "/v1/chat-flow")) {
            mvc.perform(patch(rules).contentType(PatchOperation.MEDIA_TYPE).content("""
                    [{"op":"test","path":"/rules","value":[]}]
                    """)).andExpect(status().isOk()).andExpect(content().json("{\"rules\":[]}"));
        }
        assertEquals(0, chatParams.count());
        assertEquals(0, jdbc.queryForObject("select count(*) from feature_slots", Integer.class));
    }

    /** @throws Exception if saving or restoring a transcript fails */
    @Test
    void validatesTranscriptsBeforePersistence() throws Exception {
        for (final String body : List.of(
                "{\"messages\":[]}", "{\"chatParams\":{},\"messages\":[null]}",
                "{\"chatParams\":{},\"messages\":[{\"content\":\"No role\"}]}",
                "{\"chatParams\":{},\"messages\":[{\"role\":\"assistant\"}]}")) {
            mvc.perform(post("/v1/chat-states").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/v1/chat-states").contentType(MediaType.APPLICATION_JSON)
                .content("{\"modelEntryId\":999999999,\"chatParams\":{}}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/v1/chat-states/999999999/restore")).andExpect(status().isNotFound());
        final JsonNode draft = saveState("{\"chatParams\":{}}");
        assertEquals(0, draft.get("messages").size());
    }

    /** @throws Exception if rule updates or restoration fail */
    @Test
    void restoresPreviousModelConditionsAndRejectsStaleEdits() throws Exception {
        final long first = registerModel("Routing source", "routing-source", "CHAT");
        final long second = registerModel("Routing destination", "routing-target", "CHAT");
        final var scores = List.of(new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.GT, 50.0, ChatFlowJoin.AND));
        final var previous = List.of(first);
        final var saved = saveRules(List.of(new ChatFlowRuleSettings(null, previous, scores, second)))[0];
        final JsonNode savedState = saveState("{\"chatParams\":{}}");
        mvc.perform(delete("/v1/model-entries/" + first)).andExpect(status().isNoContent());
        saveRules(List.of(saved));
        final var invalid = new ChatFlowRuleSettings(saved.id(),
                List.of(999999999L), scores, second);
        mvc.perform(patchSettings("/v1/chat-flow", json.writeValueAsString(List.of(invalid))))
                .andExpect(status().isBadRequest());
        saveRules(List.of());
        mvc.perform(patch("/v1/chat-flow").contentType(PatchOperation.MEDIA_TYPE).content(
                json.writeValueAsString(List.of(java.util.Map.of("op", "test", "path", "/rules", "value", List.of(saved))))))
                .andExpect(status().isConflict());
        final JsonNode restored = json.readTree(mvc.perform(post("/v1/chat-states/" + savedState.get("id").asLong()
                + "/restore")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(restored.get("modelEntryId").asLong(),
                restored.at("/configuration/chatFlow/0/previousModels/0").asLong());
        assertEquals(second, restored.at("/configuration/chatFlow/0/targetModelId").asLong());
    }

    /** @throws Exception if partially updating settings fails */
    @Test
    void patchesExistingSettingsWithoutReplacingUnrelatedValues() throws Exception {
        final long chat = registerModel("Chat", "chat-patch", "CHAT");
        final long parler = registerModel("Parler", "parler-patch", "TTS");
        final String model = "/v1/model-entries/" + chat;
        final String profile = model + "/chat-params";
        final String slots = "/v1/feature-slots";
        final String speechRules = "/v1/model-entries/" + parler + "/tts-description-rules";
        final String patchType = PatchOperation.MEDIA_TYPE;
        mvc.perform(patch(model).contentType(patchType).content("""
                [{"op":"replace","path":"/gpuLayers","value":12}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("Chat"))
                .andExpect(jsonPath("$.gpuLayers").value(12));

        mvc.perform(patch(profile).contentType(patchType).content("""
                [{"op":"replace","path":"/systemMessage","value":"Prompt"},
                 {"op":"replace","path":"/contextSize","value":2048}]
                """)).andExpect(status().isOk());
        mvc.perform(patch(profile).contentType(patchType).content("""
                [{"op":"replace","path":"/temperature","value":0.4}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemMessage").value("Prompt"))
                .andExpect(jsonPath("$.contextSize").value(2048));
        mvc.perform(patch(profile).contentType(patchType).content("""
                [{"op":"replace","path":"/systemMessage","value":"Unsaved"},
                 {"op":"replace","path":"/id","value":10}]
                """)).andExpect(status().isBadRequest());
        mvc.perform(get(profile)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemMessage").value("Prompt"));
        mvc.perform(patch(profile).contentType(patchType).content("""
                [{"op":"replace","path":"/systemMessage","value":null},
                 {"op":"replace","path":"/scratchPad","value":null}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemMessage").doesNotExist())
                .andExpect(jsonPath("$.scratchPad").value(""))
                .andExpect(jsonPath("$.contextSize").value(2048));

        mvc.perform(patch(slots).contentType(patchType).content("""
                [{"op":"replace","path":"/encoderScope","value":"PER_SENTENCE"}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ttsModelId").value(parler));
        mvc.perform(patch(slots).contentType(patchType).content("""
                [{"op":"replace","path":"/ttsScope","value":"PER_RESPONSE"}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.encoderScope").value("PER_SENTENCE"))
                .andExpect(jsonPath("$.ttsScope").value("PER_RESPONSE"));
        mvc.perform(patch(slots).contentType(patchType).content("""
                [{"op":"replace","path":"/encoderScope","value":null},
                 {"op":"replace","path":"/ttsScope","value":null},
                 {"op":"replace","path":"/loadOrder","value":null}]
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.encoderScope").value("PER_RESPONSE"))
                .andExpect(jsonPath("$.ttsScope").value("PER_SENTENCE"))
                .andExpect(jsonPath("$.loadOrder").value("SEQUENTIAL"));
        mvc.perform(post(model + "/load")).andExpect(status().isServiceUnavailable());

        mvc.perform(patch(speechRules).contentType(patchType).content("""
                [{"op":"test","path":"/rules","value":[]},{"op":"add","path":"/rules/-","value":
                 {"description":"A clear voice.","emotions":[{"category":"joy","operator":"GT","threshold":30,"join":"AND"}]}}]
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.rules[0].description").value("A clear voice."));
        mvc.perform(patch(speechRules).contentType(patchType).content("""
                [{"op":"test","path":"/rules","value":[]},{"op":"remove","path":"/rules/0"}]
                """)).andExpect(status().isConflict());
        mvc.perform(get(speechRules)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].description").value("A clear voice."));

        mvc.perform(patch("/v1/chat-flow").contentType(patchType).content("""
                [{"op":"test","path":"/rules","value":[]},{"op":"add","path":"/rules/-","value":
                 {"previousModels":[],"targetModelId":%d,
                  "emotions":[{"category":"sadness","operator":"GT","threshold":30,"join":"AND"}]}}]
                """.formatted(chat))).andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].id").isNumber()).andExpect(jsonPath("$.rules[0].targetModelId").value(chat));
    }

    /** @throws Exception if saving, editing or restoring a model changes another registration's profile */
    @Test
    void savedRegistrationSharesItsProfileUntilTheWorkingSettingsChange() throws Exception {
        final long id = registerModel("Notes", "notes", "SUMMARY");
        final String model = "/v1/model-entries/" + id;
        final long state = saveState("{\"chatParams\":{}}").get("id").asLong();
        final String stateUrl = "/v1/chat-states/" + state;
        final String profiles = "select count(distinct summary_params_id) from model_entry_summary_params";
        assertEquals(2, jdbc.queryForObject("select count(*) from model_entry_summary_params", Integer.class));
        assertEquals(1, jdbc.queryForObject(profiles, Integer.class));

        mvc.perform(patchSettings(model, "{\"label\":\"Renamed\"}")).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject(profiles, Integer.class));
        mvc.perform(patchSettings(model, "/summaryParams", "{\"triggerPercent\":62}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summaryParams.triggerPercent").value(62))
                .andExpect(jsonPath("$.summaryParams.id").doesNotExist())
                .andExpect(jsonPath("$.summaryProfiles").doesNotExist());
        assertEquals(2, jdbc.queryForObject(profiles, Integer.class));

        mvc.perform(post(stateUrl + "/restore")).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject(profiles, Integer.class));
        mvc.perform(delete(stateUrl)).andExpect(status().isNoContent());
        mvc.perform(get("/v1/model-entries")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].summaryParams.triggerPercent").value(75));
    }

    /** @throws Exception if a new session cannot rebuild a named state after deleting the working catalog */
    @Test
    void restoresNamedStateWithNewRegistrationIdsAcrossSessions() throws Exception {
        final long chat = registerModel("Writer", "writer", "CHAT");
        final long summary = registerModel("Notes", "notes", "SUMMARY");
        final long voice = registerModel("Speech", "voice", "QWEN3_TTS");
        final long projector = registerModel("Speaker", "speaker", "QWEN3_TTS_PROJECTOR");
        registerModel("Alternative", "alternate", "POCKET_TTS");
        mvc.perform(patchSettings("/v1/feature-slots", """
                {"summaryModelId":%d,"ttsModelId":%d,"qwen3TtsProjectorId":%d,"loadOrder":"CONCURRENT"}
                """.formatted(summary, voice, projector))).andExpect(status().isOk());
        mvc.perform(patchSettings("/v1/model-entries/" + voice, "/ttsParams", "{\"concurrentContexts\":3}"))
                .andExpect(status().isOk());
        final JsonNode saved = saveState("""
                {"name":"  Work  ","modelEntryId":%d,"chatParams":{"temperature":0.34,"scratchPad":"Notes"},
                 "preferences":{"locale":"tr","theme":"dark","audioVolume":0.32,"pausedModelId":%d,
                   "pausedTriggerPercent":70,"imageMode":false,"imageToImage":false,"textDraft":"Next",
                   "imageDraft":"Draft image","negativePrompt":"Blur"},
                 "draftReferences":[{"name":"test.png","url":"data:image/png;base64,AA=="}],
                 "messages":[{"role":"assistant","content":"Reply","audio":["data:audio/wav;base64,AQI="]}]}
                """.formatted(chat, summary));
        assertEquals("Work", saved.path("name").asText());
        final String url = "/v1/chat-states/" + saved.path("id").asText();
        mvc.perform(put(url + "/name").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + "x".repeat(161) + "\"}")).andExpect(status().isBadRequest());
        mvc.perform(put(url + "/name").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  Session A \"}")).andExpect(status().isNoContent());
        for (final long id : List.of(chat, voice, summary, projector)) {
            mvc.perform(delete("/v1/model-entries/" + id)).andExpect(status().isNoContent());
        }
        mvc.perform(get("/v1/chat-states")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Session A"))
                .andExpect(jsonPath("$[0].modelCount").value(5))
                .andExpect(jsonPath("$[0].chatModelLabel").value("Writer"))
                .andExpect(jsonPath("$[0].speechModelLabel").value("Speech"))
                .andExpect(jsonPath("$[0].messages").doesNotExist());
        final var response = mvc.perform(post(url + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Session A"))
                .andExpect(jsonPath("$.preferences.textDraft").value("Next"))
                .andExpect(jsonPath("$.preferences.audioVolume").value(0.32))
                .andExpect(jsonPath("$.draftReferences[0].name").value("test.png"))
                .andExpect(jsonPath("$.messages[0].audio[0]").value("data:audio/wav;base64,AQI="))
                .andReturn().getResponse();
        final JsonNode restored = json.readTree(response.getContentAsString());
        final JsonNode catalog = json.readTree(mvc.perform(get("/v1/model-entries")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5)).andExpect(jsonPath("$[2].ttsParams.concurrentContexts").value(3))
                .andReturn().getResponse().getContentAsString());
        assertNotEquals(chat, restored.path("modelEntryId").asLong());
        assertEquals(catalog.at("/0/id"), restored.path("modelEntryId"));
        assertEquals(catalog.at("/1/id"), restored.at("/preferences/pausedModelId"));
        mvc.perform(get("/v1/model-entries/" + restored.path("modelEntryId").asLong() + "/chat-params"))
                .andExpect(jsonPath("$.temperature").value(0.34)).andExpect(jsonPath("$.scratchPad").value("Notes"));
        mvc.perform(get("/v1/feature-slots")).andExpect(status().isOk())
                .andExpect(jsonPath("$.summaryModelId").value(catalog.at("/1/id").asLong()))
                .andExpect(jsonPath("$.ttsModelId").value(catalog.at("/2/id").asLong()))
                .andExpect(jsonPath("$.qwen3TtsProjectorId").value(catalog.at("/3/id").asLong()))
                .andExpect(jsonPath("$.loadOrder").value("CONCURRENT"));
    }

    /** @throws Exception if an incomplete state replaces any part of the current catalog */
    @Test
    void rollsBackInsteadOfSilentlyClearingAMissingSlot() throws Exception {
        final long voice = registerModel("Original", "voice", "QWEN3_TTS");
        final long state = saveState("{\"chatParams\":{}}").get("id").asLong();
        final String path = "/v1/model-entries/" + voice;
        mvc.perform(patchSettings(path, "{\"label\":\"Working\"}")).andExpect(status().isOk());
        final long alternative = registerModel("Alternative", "other", "POCKET_TTS");
        mvc.perform(patchSettings("/v1/feature-slots", "{\"ttsModelId\":" + alternative + "}")).andExpect(status().isOk());
        jdbc.update("update feature_slots set tts_model_id = ? where id = "
                + "(select feature_slots_id from chat_state where id = ?)", voice, state);
        mvc.perform(post("/v1/chat-states/" + state + "/restore")).andExpect(status().isConflict());
        mvc.perform(get("/v1/model-entries")).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].label").value("Working"));
        mvc.perform(get("/v1/feature-slots")).andExpect(jsonPath("$.ttsModelId").value(alternative));
    }

    /** @throws Exception if selecting either speech backend fails */
    @Test
    void selectsPocketAndParlerInTheSameSpeechSlot() throws Exception {
        final long pocket = registerModel("Pocket", "pocket-tts-en", "POCKET_TTS");
        final long residual = registerModel("Residual", "qwen3tts", "QWEN3_TTS");
        final long parler = registerModel("Parler", "parler", "TTS");
        final String model = "/v1/model-entries/" + pocket;
        mvc.perform(get("/v1/feature-slots")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ttsModelId").value(pocket));
        mvc.perform(patchSettings("/v1/feature-slots", "{\"loadOrder\":\"ENCODERS_FIRST\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.loadOrder").value("SEQUENTIAL"));
        final long encoder = registerModel("Projector", "mmproj", "POCKET_TTS_PROJECTOR");
        mvc.perform(get("/v1/feature-slots")).andExpect(jsonPath("$.pocketTtsProjectorId").value(encoder));
        mvc.perform(delete("/v1/model-entries/" + encoder)).andExpect(status().isNoContent());
        mvc.perform(get("/v1/feature-slots")).andExpect(jsonPath("$.pocketTtsProjectorId").isEmpty());
        mvc.perform(get(model + "/chat-params")).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(4096)).andExpect(jsonPath("$.maxTokens").value(0));
        mvc.perform(get(model + "/tts-description-rules")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(model, "/ttsParams", """
                {"concurrentContexts":3,"streamGeneration":true}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.ttsParams.concurrentContexts").value(3));
        for (final long id : List.of(pocket, residual)) {
            final String url = "/v1/model-entries/" + id;
            mvc.perform(patchSettings(url, "/ttsParams", "{\"gpuMemoryBudgetMiB\":6144}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ttsParams.gpuMemoryBudgetMiB").value(6144));
            mvc.perform(patchSettings(url + "/chat-params", "{\"rngSeed\":null}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.rngSeed").value(-1));
            mvc.perform(get(url + "/chat-params")).andExpect(jsonPath("$.rngSeed").value(-1));
            mvc.perform(patchSettings(url + "/chat-params", "{\"rngSeed\":0}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.rngSeed").value(0));
        }
        for (final long id : List.of(parler, pocket, residual)) {
            mvc.perform(patchSettings("/v1/feature-slots", "{\"ttsModelId\":" + id + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ttsModelId").value(id));
        }
        mvc.perform(get("/v1/model-entries")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ttsParams.streamGeneration").value(true))
                .andExpect(jsonPath("$[1].ttsParams.streamGeneration").value(false));
    }

    /** @throws Exception if storing, replacing or restoring model recordings fails */
    @Test
    void copiesRecordingsWithEachRegistrationAndSavedState() throws Exception {
        final String qwen = "/v1/model-entries/" + registerModel("Voice", "voice", "QWEN3_TTS");
        final String pocket = "/v1/model-entries/" + registerModel("Pocket", "pocket", "POCKET_TTS");
        final String first = qwen + "/voice-sample";
        final String second = pocket + "/voice-sample";
        final String wav = "UklGRiYAAABXQVZFZm10IBAAAAABAAEAwF0AAIC7AAACABAAZGF0YQIAAAAAAA==";
        final String other = wav.replace("AAAAAA==", "AAABAA==");
        mvc.perform(put(first).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"fake.mp3\",\"audio\":\"QUJDRA==\"}")).andExpect(status().isBadRequest());
        final String upload = json.writeValueAsString(java.util.Map.of("name", "Test voice", "audio", wav));
        for (final String url : List.of(first, second)) {
            mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(upload)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.mediaType").value("audio/wav")).andExpect(jsonPath("$.audio").doesNotExist());
        }
        final long projector = registerModel("Projector", "first", "QWEN3_TTS_PROJECTOR");
        final long alternate = registerModel("Alternate", "other", "QWEN3_TTS_PROJECTOR");
        final long encoder = registerModel("Pocket encoder", "encoder", "POCKET_TTS_PROJECTOR");
        final String slots = "/v1/feature-slots";
        mvc.perform(get(slots)).andExpect(jsonPath("$.qwen3TtsProjectorId").value(projector))
                .andExpect(jsonPath("$.pocketTtsProjectorId").value(encoder))
                .andExpect(jsonPath("$.loadOrder").value("SEQUENTIAL"));
        mvc.perform(patchSettings(slots, "{\"qwen3TtsProjectorId\":" + encoder + "}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"ttsModelId\":" + projector + "}")).andExpect(status().isBadRequest());
        mvc.perform(get("/v1/model-entries")).andExpect(jsonPath("$[0].ttsParams.projectorPath").doesNotExist())
                .andExpect(jsonPath("$[2].ttsParams").doesNotExist());
        final String state = "/v1/chat-states/" + saveState("{\"chatParams\":{}}").get("id").asText();
        assertEquals(4, jdbc.queryForObject("select count(*) from voice_sample", Integer.class));
        mvc.perform(put(first).contentType(MediaType.APPLICATION_JSON).content(upload.replace(wav, other)))
                .andExpect(status().isOk());
        mvc.perform(get(first + "/audio")).andExpect(content().string(other));
        mvc.perform(get(second + "/audio")).andExpect(content().string(wav));
        mvc.perform(delete(second)).andExpect(status().isNoContent());
        mvc.perform(get(second + "/audio")).andExpect(status().isNotFound());
        mvc.perform(patchSettings(slots, "{\"qwen3TtsProjectorId\":" + alternate + ",\"loadOrder\":\"CONCURRENT\"}"))
                .andExpect(status().isOk());
        final String later = "/v1/chat-states/" + saveState("{\"chatParams\":{}}").get("id").asText();
        mvc.perform(post(state + "/restore")).andExpect(status().isOk());
        mvc.perform(get(slots)).andExpect(jsonPath("$.qwen3TtsProjectorId").value(projector))
                .andExpect(jsonPath("$.pocketTtsProjectorId").value(encoder))
                .andExpect(jsonPath("$.loadOrder").value("SEQUENTIAL"));
        mvc.perform(get(first + "/audio")).andExpect(content().string(wav));
        mvc.perform(get(second + "/audio")).andExpect(content().string(wav));
        assertEquals(5, jdbc.queryForObject("select count(*) from voice_sample", Integer.class));
        mvc.perform(post(later + "/restore")).andExpect(status().isOk());
        mvc.perform(get(slots)).andExpect(jsonPath("$.qwen3TtsProjectorId").value(alternate))
                .andExpect(jsonPath("$.loadOrder").value("CONCURRENT"));
        mvc.perform(get(first + "/audio")).andExpect(content().string(other));
        mvc.perform(get(second + "/audio")).andExpect(status().isNotFound());
        mvc.perform(delete(state)).andExpect(status().isNoContent());
        mvc.perform(delete(later)).andExpect(status().isNoContent());
        assertEquals(1, jdbc.queryForObject("select count(*) from voice_sample", Integer.class));
        mvc.perform(delete(qwen)).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("select count(*) from voice_sample", Integer.class));
    }

    /** @throws Exception if saving a larger or reduced speech limit fails */
    @Test
    void savesSpeechConcurrencyWithoutAMachineSpecificCap() throws Exception {
        final long parler = registerModel("Concurrent Parler", "concurrent-parler", "TTS");
        final String model = "/v1/model-entries/" + parler;
        mvc.perform(patchSettings(model + "/chat-params", "{\"contextSize\":2048}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(2048))
                .andExpect(jsonPath("$.concurrentContexts").doesNotExist());
        mvc.perform(patchSettings(model, "/ttsParams", """
                {"concurrentContexts":24,"streamGeneration":true,
                 "playSteps":96,"stride":8192,"repeatPenalty":1.15,"gpuMemoryBudgetMiB":7885}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.ttsParams.concurrentContexts").value(24));
        mvc.perform(patchSettings(model, "/ttsParams", "{\"concurrentContexts\":12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ttsParams.concurrentContexts").value(12))
                .andExpect(jsonPath("$.ttsParams.streamGeneration").value(true))
                .andExpect(jsonPath("$.ttsParams.playSteps").value(96))
                .andExpect(jsonPath("$.ttsParams.stride").value(8192))
                .andExpect(jsonPath("$.ttsParams.gpuMemoryBudgetMiB").value(7885))
                .andExpect(jsonPath("$.ttsParams.repeatPenalty").value(1.15));
        mvc.perform(patchSettings(model, "/ttsParams", "{\"concurrentContexts\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patchSettings(model, "/ttsParams", "{\"concurrentContexts\":2,\"gpuMemoryBudgetMiB\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ttsParams.concurrentContexts").value(2))
                .andExpect(jsonPath("$.ttsParams.gpuMemoryBudgetMiB").isEmpty());
    }

    /** @throws Exception if an HTTP request fails */
    @Test
    void growsTheSavedEncoderContextIndependentlyOfOtherParameters() throws Exception {
        final long encoder = registerModel("Small T5", "small-t5", "T5_ENCODER");
        final String profile = "/v1/model-entries/" + encoder + "/chat-params";
        mvc.perform(patchSettings(profile, """
                {"contextSize":64,"batchSize":32,"uBatchSize":16}
                """)).andExpect(status().isOk());
        mvc.perform(patch(profile).contentType(PatchOperation.MEDIA_TYPE).content("""
                [{"op":"test","path":"/contextSize","value":64},
                 {"op":"replace","path":"/contextSize","value":128}]
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.contextSize").value(128));
        mvc.perform(patch(profile).contentType(PatchOperation.MEDIA_TYPE).content("""
                [{"op":"test","path":"/contextSize","value":64},
                 {"op":"replace","path":"/contextSize","value":96}]
                """)).andExpect(status().isConflict());
        mvc.perform(get(profile)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(128))
                .andExpect(jsonPath("$.batchSize").value(32))
                .andExpect(jsonPath("$.uBatchSize").value(16));
    }

    /** @throws Exception if an HTTP request fails */
    @Test
    void restoresEveryModelAndFeatureFromTheSameSavedState() throws Exception {
        final long first = registerModel("First chat", "first-chat", "CHAT");
        final long second = registerModel("Second chat", "second-chat", "CHAT");
        final long bert = registerModel("GoEmotions", "go-emotions", "BERT_ENCODER");
        final long t5 = registerModel("T5", "t5", "T5_ENCODER");
        final long parler = registerModel("Parler", "parler", "TTS");
        final String slotsUrl = "/v1/feature-slots";
        final String modelParamsUrl = "/v1/model-entries/" + second + "/chat-params";
        final String bertParamsUrl = "/v1/model-entries/" + bert + "/chat-params";
        final String t5ParamsUrl = "/v1/model-entries/" + t5 + "/chat-params";
        final String parlerParamsUrl = "/v1/model-entries/" + parler + "/chat-params";
        final String speechRulesUrl = "/v1/model-entries/" + parler + "/tts-description-rules";
        mvc.perform(get(bertParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512));
        mvc.perform(get(t5ParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512));
        mvc.perform(get(parlerParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(4096))
                .andExpect(jsonPath("$.maxTokens").value(0));
        mvc.perform(get(speechRulesUrl)).andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(0));
        mvc.perform(patchSettings(bertParamsUrl, """
                {"contextSize":512,"batchSize":256,"uBatchSize":64}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(t5ParamsUrl, """
                {"contextSize":256,"batchSize":128,"uBatchSize":32}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(parlerParamsUrl, """
                {"contextSize":2048,"maxTokens":0}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings("/v1/model-entries/" + parler, "/ttsParams", """
                {"concurrentContexts":3,"streamGeneration":true,"playSteps":96,"stride":8192}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(modelParamsUrl, """
                {"temperature":0.3,"systemMessage":"Second prompt 1","scratchPad":"Second notes 1",
                "bannedPhrases":["first phrase","second phrase"]}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(slotsUrl, """
                {"bertModelId":%d,"t5ModelId":%d,"ttsModelId":%d,"encoderScope":"PER_SENTENCE",
                "ttsScope":"PER_RESPONSE","loadOrder":"ENCODERS_FIRST"}
                """.formatted(bert, t5, parler))).andExpect(status().isOk())
                .andExpect(jsonPath("$.encoderScope").value("PER_SENTENCE"))
                .andExpect(jsonPath("$.ttsScope").value("PER_RESPONSE"))
                .andExpect(jsonPath("$.loadOrder").value("ENCODERS_FIRST"));
        assertRestoredFeatureSlots(slotsUrl, bert, t5, parler);
        final ChatFlowEmotionConditionSettings anger = new ChatFlowEmotionConditionSettings(
                "anger", ChatFlowComparison.GT, 30.0, ChatFlowJoin.AND);
        final TtsDescriptionRuleSettings animated = new TtsDescriptionRuleSettings(
                "Elisabeth speaks in an angry animated tone.", List.of(anger, new ChatFlowEmotionConditionSettings(
                        "fear", ChatFlowComparison.GTE, 40.5, ChatFlowJoin.OR)));
        final TtsDescriptionRuleSettings calm = new TtsDescriptionRuleSettings("Thomas speaks calmly.", List.of(anger));
        mvc.perform(patchSettings(speechRulesUrl, json.writeValueAsString(List.of(animated, calm))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules[1].description").value(calm.description()));
        final ChatFlowRuleSettings[] rules = saveRules(List.of(
                new ChatFlowRuleSettings(null, List.of(), List.of(anger), second),
                new ChatFlowRuleSettings(null, List.of(), List.of(anger), first)));

        final JsonNode firstState = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.2,"systemMessage":"First prompt 1",
                "scratchPad":"First notes 1"},"messages":[{"role":"user","content":"First conversation"},
                {"role":"assistant","content":"First reply","emotion":{"anger":42.5},
                "audio":["data:audio/wav;base64,AAA=","data:audio/wav;base64,AQI="]}]}
                """.formatted(first));
        mvc.perform(patchSettings(modelParamsUrl, """
                {"temperature":0.6,"systemMessage":"Second prompt 2","scratchPad":"Second notes 2"}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(bertParamsUrl, """
                {"contextSize":384,"batchSize":192,"uBatchSize":96}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(t5ParamsUrl, """
                {"contextSize":512,"batchSize":256,"uBatchSize":128}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(parlerParamsUrl, """
                {"contextSize":1024,"maxTokens":300}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings("/v1/model-entries/" + parler, "/ttsParams", """
                {"concurrentContexts":1,"streamGeneration":false}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(slotsUrl, """
                {"bertModelId":null,"t5ModelId":null,"ttsModelId":null,
                 "encoderScope":"PER_RESPONSE","ttsScope":"PER_SENTENCE","loadOrder":"SEQUENTIAL"}
                """)).andExpect(status().isOk());
        saveRules(List.of(rules[1], rules[0]));
        final TtsDescriptionRuleSettings quieter = new TtsDescriptionRuleSettings(
                "Elisabeth speaks quietly.", animated.emotions());
        mvc.perform(patchSettings(speechRulesUrl, json.writeValueAsString(List.of(calm, quieter))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules[0].description").value(calm.description()));
        final JsonNode secondState = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.8,"systemMessage":"First prompt 2",
                "scratchPad":"First notes 2"},"messages":[]}
                """.formatted(first));
        mvc.perform(patchSettings(speechRulesUrl, "[]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(0));

        final String firstPath = "/v1/chat-states/" + firstState.get("id").asLong();
        final String secondPath = "/v1/chat-states/" + secondState.get("id").asLong();
        final String firstProfile = "$.modelChatParams['" + first + "']";
        final String secondProfile = "$.modelChatParams['" + second + "']";
        new JsonPathExpectationsHelper("$.additionalChatParams").doesNotExist(firstState.toString());
        assertSavedStateValue(firstState, firstProfile + ".systemMessage", "First prompt 1");
        assertSavedStateValue(firstState, firstProfile + ".scratchPad", "First notes 1");
        assertSavedStateValue(firstState, secondProfile + ".temperature", 0.3);
        assertSavedStateValue(firstState, secondProfile + ".systemMessage", "Second prompt 1");
        assertSavedStateValue(firstState, secondProfile + ".scratchPad", "Second notes 1");
        assertSavedStateValue(firstState, secondProfile + ".bannedPhrases[1]", "second phrase");
        assertSavedStateValue(firstState, "$.modelChatParams['" + parler + "'].contextSize", 2048);
        assertSavedStateValue(firstState, "$.modelChatParams['" + parler + "'].maxTokens", 0);
        assertSavedStateValue(firstState, "$.modelEntries[4].ttsDescriptionRules[0].description", animated.description());
        assertSavedStateValue(firstState, "$.modelEntries[4].ttsDescriptionRules[1].description", calm.description());
        assertSavedStateValue(firstState, "$.configuration.featureSlots.ttsModelId", parler);
        assertSavedStateValue(firstState, "$.configuration.featureSlots.encoderScope", "PER_SENTENCE");
        assertSavedStateValue(firstState, "$.configuration.featureSlots.ttsScope", "PER_RESPONSE");
        assertSavedStateValue(firstState, "$.configuration.featureSlots.loadOrder", "ENCODERS_FIRST");
        assertSavedStateValue(firstState, "$.configuration.chatFlow[0].targetModelId", second);
        assertSavedStateValue(firstState, "$.messages[0].content", "First conversation");
        assertSavedStateValue(firstState, "$.messages[1].emotion.anger", 42.5);
        assertSavedStateValue(firstState, "$.messages[1].audio[0]", "data:audio/wav;base64,AAA=");
        assertSavedStateValue(firstState, "$.messages[1].audio[1]", "data:audio/wav;base64,AQI=");
        assertSavedStateValue(secondState, firstProfile + ".systemMessage", "First prompt 2");
        assertSavedStateValue(secondState, secondProfile + ".scratchPad", "Second notes 2");
        new JsonPathExpectationsHelper("$.configuration.featureSlots.ttsModelId").assertValueIsEmpty(secondState.toString());
        assertSavedStateValue(secondState, "$.configuration.featureSlots.encoderScope", "PER_RESPONSE");
        assertSavedStateValue(secondState, "$.configuration.featureSlots.ttsScope", "PER_SENTENCE");
        assertSavedStateValue(secondState, "$.configuration.featureSlots.loadOrder", "SEQUENTIAL");
        assertSavedStateValue(secondState, "$.configuration.chatFlow[0].targetModelId", first);

        mvc.perform(delete("/v1/model-entries/" + second)).andExpect(status().isNoContent());
        mvc.perform(patchSettings("/v1/model-entries/" + first, """
                {"label":"Changed chat","path":"/different.gguf","gpuLayers":12,"purpose":"CHAT"}
                """)).andExpect(status().isOk());
        registerModel("Later registration", "later-model", "CHAT");
        final JsonNode restored = json.readTree(mvc.perform(post(firstPath + "/restore"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.modelEntryId").value(first))
                .andExpect(jsonPath("$.modelEntries[0].path").value("/models/first-chat.gguf"))
                .andExpect(jsonPath("$.modelEntries[0].gpuLayers").value(0))
                .andExpect(jsonPath("$.modelEntries[1].label").value("Second chat"))
                .andExpect(jsonPath("$.modelEntries[4].ttsParams.concurrentContexts").value(3))
                .andExpect(jsonPath("$.messages[1].emotion.anger").value(42.5))
                .andExpect(jsonPath("$.messages[1].audio[0]").value("data:audio/wav;base64,AAA="))
                .andExpect(jsonPath("$.messages[1].audio[1]").value("data:audio/wav;base64,AQI="))
                .andReturn().getResponse().getContentAsString());
        final long restoredSecond = restored.get("modelEntries").get(1).get("id").asLong();
        mvc.perform(get("/v1/model-entries")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5)).andExpect(jsonPath("$[1].id").value(restoredSecond));
        mvc.perform(get("/v1/model-entries/" + restoredSecond + "/chat-params")).andExpect(status().isOk())
                .andExpect(jsonPath("$.systemMessage").value("Second prompt 1"));
        mvc.perform(get(bertParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512))
                .andExpect(jsonPath("$.batchSize").value(256))
                .andExpect(jsonPath("$.uBatchSize").value(64));
        mvc.perform(get(t5ParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(256))
                .andExpect(jsonPath("$.batchSize").value(128))
                .andExpect(jsonPath("$.uBatchSize").value(32));
        mvc.perform(get(parlerParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(2048))
                .andExpect(jsonPath("$.maxTokens").value(0));
        mvc.perform(get(speechRulesUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].description").value(animated.description()))
                .andExpect(jsonPath("$.rules[0].emotions[1].join").value("OR"))
                .andExpect(jsonPath("$.rules[0].emotions[1].threshold").value(40.5))
                .andExpect(jsonPath("$.rules[1].description").value(calm.description()));
        assertRestoredFeatureSlots(slotsUrl, bert, t5, parler);
        mvc.perform(get("/v1/chat-flow")).andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].targetModelId").value(restoredSecond));
        final JsonNode fromRestored = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.4,"systemMessage":"First prompt 3"},"messages":[]}
                """.formatted(first));
        assertSavedStateValue(fromRestored, firstProfile + ".systemMessage", "First prompt 3");
        assertSavedStateValue(fromRestored, "$.modelChatParams['" + restoredSecond + "'].systemMessage", "Second prompt 1");
        assertSavedStateValue(fromRestored, "$.configuration.featureSlots.ttsModelId", parler);
        assertSavedStateValue(fromRestored, "$.configuration.chatFlow[0].targetModelId", restoredSecond);

        mvc.perform(post(secondPath + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath(firstProfile + ".systemMessage").value("First prompt 2"))
                .andExpect(jsonPath("$.configuration.featureSlots.ttsModelId").isEmpty())
                .andExpect(jsonPath("$.modelEntries[1].id").value(restoredSecond))
                .andExpect(jsonPath("$.modelEntries[4].ttsParams.concurrentContexts").value(1));
        mvc.perform(get(bertParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(384))
                .andExpect(jsonPath("$.batchSize").value(192))
                .andExpect(jsonPath("$.uBatchSize").value(96));
        mvc.perform(get(t5ParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512))
                .andExpect(jsonPath("$.batchSize").value(256))
                .andExpect(jsonPath("$.uBatchSize").value(128));
        mvc.perform(get(parlerParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(1024))
                .andExpect(jsonPath("$.maxTokens").value(300));
        mvc.perform(get(speechRulesUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].description").value(calm.description()))
                .andExpect(jsonPath("$.rules[1].description").value(quieter.description()));

        verifySavedStateOwnershipAndDeletion(firstState, second, firstPath, secondState);
    }

    /** @throws Exception if the optional scene model or its prompt profile fails to round-trip */
    @Test
    void restoresScenePromptAssignmentAndInstructions() throws Exception {
        final String slots = "/v1/feature-slots";
        final long chat = registerModel("Chat", "chat", "CHAT");
        final long scene = registerModel("Scene", "scene", "SCENE_PROMPT");
        final long pup = registerModel("Upsampler", "pup", "FLUX_PUP");
        final String registration = "/v1/model-entries/" + scene;
        final String profile = registration + "/chat-params";
        mvc.perform(get(slots)).andExpect(jsonPath("$.scenePromptModelId").isEmpty());
        mvc.perform(get("/v1/model-entries"))
                .andExpect(jsonPath("$[0].scenePromptParams").doesNotExist())
                .andExpect(jsonPath("$[2].scenePromptParams").doesNotExist())
                .andExpect(jsonPath("$[1].scenePromptParams.systemMessage").value("${chatModelSystemMessage}"))
                .andExpect(jsonPath("$[1].scenePromptParams.imagePromptGenerationMessage").value(
                        "Describe the current scene in the form of a detailed image generation prompt."));
        mvc.perform(get(profile)).andExpect(jsonPath("$.systemMessage").isEmpty())
                .andExpect(jsonPath("$.imagePromptGenerationMessage").doesNotExist());
        mvc.perform(patchSettings(profile, "{\"imagePromptGenerationMessage\":\"Misplaced\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patchSettings("/v1/model-entries/" + chat, "/scenePromptParams", "{\"systemMessage\":\"Misplaced\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"scenePromptModelId\":" + chat + "}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"scenePromptModelId\":" + pup + "}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"fluxPupId\":" + scene + "}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"scenePromptModelId\":" + scene + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fluxPupId").value(pup));
        mvc.perform(patchSettings(slots, "{\"fluxPupId\":null}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scenePromptModelId").value(scene));
        mvc.perform(patchSettings(registration, "/scenePromptParams", "{\"systemMessage\":\"Only a caption\"}"))
                .andExpect(status().isOk());
        mvc.perform(patchSettings(registration, "/scenePromptParams", "{\"imagePromptGenerationMessage\":\"Describe the landscape\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.scenePromptParams.systemMessage").value("Only a caption"));
        assertEquals(0, chatParams.count());
        mvc.perform(patchSettings(profile, "{\"maxTokens\":333}")).andExpect(status().isOk());
        final JsonNode savedState = saveState("{\"chatParams\":{}}");
        assertEquals("Only a caption", savedState.at("/modelEntries/1/scenePromptParams/systemMessage").asText());
        assertFalse(savedState.at("/modelChatParams/" + scene).has("imagePromptGenerationMessage"));
        mvc.perform(delete(registration)).andExpect(status().isNoContent());
        mvc.perform(patchSettings(slots, "{\"fluxPupId\":" + pup + "}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.scenePromptModelId").isEmpty());
        mvc.perform(post("/v1/chat-states/" + savedState.get("id").asLong() + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.modelEntries[1].scenePromptParams.systemMessage").value("Only a caption"))
                .andExpect(jsonPath("$.modelEntries[1].scenePromptParams.imagePromptGenerationMessage").value("Describe the landscape"));
        final long restored = catalog.requireScenePromptModel().model().getId();
        assertNotEquals(scene, restored);
        mvc.perform(get(slots)).andExpect(jsonPath("$.scenePromptModelId").value(restored))
                .andExpect(jsonPath("$.fluxPupId").isEmpty());
        mvc.perform(get("/v1/model-entries/" + restored + "/chat-params"))
                .andExpect(jsonPath("$.systemMessage").isEmpty())
                .andExpect(jsonPath("$.imagePromptGenerationMessage").doesNotExist())
                .andExpect(jsonPath("$.maxTokens").value(333));
    }

    /** @throws Exception if the catalog cannot route the active transformer to its own conditioning models */
    @Test
    void selectsDevEncodersAndOptionalStages() throws Exception {
        final String slots = "/v1/feature-slots";
        final String models = "/v1/model-entries/";
        final long first = registerModel("FLUX.1", "flux1", "FLUX_1");
        final long clip = registerModel("CLIP", "clip", "FLUX_CLIP");
        final long t5 = registerModel("T5", "xxl", "FLUX_T5");
        final long vae1 = registerModel("VAE 1", "vae1", "FLUX_1_VAE");
        final long second = registerModel("FLUX.2", "flux2", "FLUX_2");
        final long mistral = registerModel("Mistral", "mistral", "FLUX_MISTRAL");
        final long shared = registerModel("Shared", "vae", "FLUX_VAE");
        final long third = registerModel("FLUX.3", "flux3", "FLUX");
        final long qwen = registerModel("Qwen", "qwen", "FLUX_ENCODER");
        final long pup = registerModel("PUP", "pup", "FLUX_PUP");
        final long lora = registerModel("Adapter", "adapter", "FLUX_LORA");
        final var one = catalog.requireImageModels();
        assertEquals(first, one.model().getId());
        assertEquals(clip, one.clip().getId());
        assertEquals(t5, one.encoder().getId());
        assertEquals(vae1, one.vae().getId());
        assertEquals(3.5f, one.model().getFluxParams().guidanceScale());
        assertEquals(pup, one.upsampler().model().getId());
        mvc.perform(patchSettings(models + lora, "{\"adapterWeight\":0.75}")).andExpect(status().isOk());
        mvc.perform(patchSettings(slots, "{\"fluxModelId\":" + second + "}")).andExpect(status().isOk());
        mvc.perform(patchSettings(models + second, "/fluxParams", "{\"guidanceScale\":-1}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(models + second, "/fluxParams", "{\"guidanceScale\":2.75}")).andExpect(status().isOk());
        final var two = catalog.requireImageModels();
        assertEquals(mistral, two.encoder().getId());
        assertEquals(pup, two.upsampler().model().getId());
        assertEquals(shared, two.vae().getId());
        assertEquals(2.75f, two.model().getFluxParams().guidanceScale());
        assertEquals(0.75f, two.lora().getAdapterWeight());
        mvc.perform(patchSettings(models + qwen + "/chat-params", "{\"contextSize\":1024}")).andExpect(status().isOk());
        mvc.perform(patchSettings(models + pup + "/chat-params", "{\"systemMessage\":\"Expand colors\"}")).andExpect(status().isOk());
        mvc.perform(patchSettings(slots, "{\"fluxModelId\":" + third + "}")).andExpect(status().isOk());
        final var three = catalog.requireImageModels();
        assertEquals(pup, three.upsampler().model().getId());
        assertEquals(0.0f, three.upsampler().profile().getTemperature());
        assertEquals("Expand colors", three.upsampler().profile().getSystemMessage());
        assertEquals(1024, three.tokenLimit());
        assertEquals(1.0f, three.model().getFluxParams().guidanceScale());
        mvc.perform(patchSettings(slots, "{\"fluxPupId\":null,\"fluxLoraId\":null}")).andExpect(status().isOk());
        final var direct = catalog.requireImageModels();
        assertEquals(qwen, direct.encoder().getId());
        assertEquals(1024, direct.tokenLimit());
        assertNull(direct.upsampler());
        assertNull(direct.lora());
    }

    /** @throws Exception if a saved configuration leaks into the working catalog */
    @Test
    void assignsKleinEncodersIndependentlyOfSavedStates() throws Exception {
        final String slots = "/v1/feature-slots";
        final String models = "/v1/model-entries/";
        final long klein = registerModel("Klein 9B", "klein", "FLUX_2_KLEIN");
        final long qwen = registerModel("Qwen3 8B", "qwen3", "FLUX_QWEN");
        registerModel("VAE", "ae", "FLUX_VAE");
        final long base = registerModel("Klein Base", "base", "FLUX_2_KLEIN_BASE");
        final long third = registerModel("Image Base", "image-base", "FLUX_3_KLEIN_BASE");
        final long vl = registerModel("Qwen3 VL", "vl", "FLUX_ENCODER");
        final var first = catalog.requireImageModels();
        assertEquals(klein, first.model().getId());
        assertEquals(qwen, first.encoder().getId());
        assertEquals(4, first.model().getFluxParams().steps());
        mvc.perform(patchSettings(models + klein, "/fluxParams", """
                {"capacity":65536,"strength":0.6}
                """)).andExpect(status().isOk());
        mvc.perform(patchSettings(models + klein, "/fluxParams", "{\"capacity\":32}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(models + klein, "/fluxParams", "{\"strength\":2}")).andExpect(status().isBadRequest());
        final JsonNode saved = saveState("{\"chatParams\":{}}");
        mvc.perform(patchSettings(slots, "{\"fluxModelId\":" + base + "}")).andExpect(status().isOk());
        final var second = catalog.requireImageModels();
        assertEquals(qwen, second.encoder().getId());
        assertEquals(4f, second.model().getFluxParams().guidanceScale());
        mvc.perform(patchSettings(slots, "{\"fluxModelId\":" + third + "}")).andExpect(status().isOk());
        assertEquals(vl, catalog.requireImageModels().encoder().getId());
        mvc.perform(delete(models + qwen)).andExpect(status().isNoContent());
        mvc.perform(get(slots)).andExpect(jsonPath("$.fluxQwenId").isEmpty());
        mvc.perform(post("/v1/chat-states/" + saved.get("id") + "/restore")).andExpect(status().isOk());
        final var restored = catalog.requireImageModels();
        assertEquals(klein, restored.model().getId());
        assertEquals("Qwen3 8B", restored.encoder().getLabel());
        assertEquals(65536, restored.model().getFluxParams().capacity());
        assertEquals(0.6f, restored.model().getFluxParams().strength());
    }

    /** @throws Exception if a FLUX role, assignment or generation parameter fails to round-trip */
    @Test
    void savesImageModelsAndRestoresAssignments() throws Exception {
        final String slots = "/v1/feature-slots";
        final String models = "/v1/model-entries/";
        mvc.perform(patchSettings(slots, "{\"encoderScope\":\"PER_SENTENCE\"}")).andExpect(status().isOk());
        final long encoder = registerModel("Qwen", "qwen", "FLUX_ENCODER");
        mvc.perform(get(models + encoder + "/chat-params")).andExpect(jsonPath("$.contextSize").value(4096));
        mvc.perform(patchSettings(models + encoder + "/chat-params", "{\"contextSize\":8000}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patchSettings(models + encoder + "/chat-params", "{\"contextSize\":480}"))
                .andExpect(status().isOk());
        final long flux = registerModel("Klein", "klein", "FLUX");
        final long vae = json.readTree(mvc.perform(post("/v1/model-entries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"label":"VAE","path":"/models/ae.safetensors","purpose":"FLUX_VAE"}
                        """)).andExpect(status().isCreated()).andExpect(jsonPath("$.gpuLayers").value(-1))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        final long other = registerModel("Other", "alternate", "FLUX");
        mvc.perform(get(slots)).andExpect(jsonPath("$.fluxEncoderId").value(encoder))
                .andExpect(jsonPath("$.fluxModelId").value(flux)).andExpect(jsonPath("$.fluxVaeId").value(vae))
                .andExpect(jsonPath("$.encoderScope").value("PER_SENTENCE"));
        mvc.perform(patchSettings(slots, "{\"fluxVaeId\":" + encoder + "}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(slots, "{\"fluxModelId\":" + other + "}")).andExpect(status().isOk());
        mvc.perform(patchSettings(models + other, "/fluxParams", "{\"width\":513}")).andExpect(status().isBadRequest());
        mvc.perform(patchSettings(models + other, "/fluxParams", """
                {"width":640,"height":384,"steps":12,"shift":14.5,"seed":123}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.fluxParams.width").value(640));
        final JsonNode saved = saveState("{\"chatParams\":{}}");
        mvc.perform(delete(models + vae)).andExpect(status().isNoContent());
        mvc.perform(patchSettings(models + other, "{\"purpose\":\"CHAT\"}")).andExpect(status().isOk());
        mvc.perform(get(slots)).andExpect(jsonPath("$.fluxVaeId").isEmpty()).andExpect(jsonPath("$.fluxModelId").isEmpty());
        final JsonNode restored = json.readTree(mvc.perform(post("/v1/chat-states/" + saved.get("id") + "/restore"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.modelEntries[2].path").value("/models/ae.safetensors"))
                .andExpect(jsonPath("$.modelEntries[3].fluxParams.steps").value(12))
                .andExpect(jsonPath("$.modelEntries[3].fluxParams.shift").value(14.5))
                .andExpect(jsonPath("$.modelEntries[3].fluxParams.seed").value(123))
                .andExpect(jsonPath("$.modelEntries[3].fluxParams.height").value(384))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(get(slots)).andExpect(jsonPath("$.fluxEncoderId").value(encoder))
                .andExpect(jsonPath("$.fluxModelId").value(other))
                .andExpect(jsonPath("$.fluxVaeId").value(restored.at("/modelEntries/2/id").asLong()));
    }

    /** Verifies image attachments survive savedState copying and database restoration. */
    @Test
    void restoresAssistantImage() throws Exception {
        final long modelId = registerModel("Klein", "klein", "FLUX_3_KLEIN_BASE");
        final JsonNode state = saveState("""
                {"chatParams":{},"messages":[{"role":"user","content":"Hello"},
                {"role":"assistant","content":"Generated image","imagePng":"iVBORw0KGgo=",
                 "imageDetails":{"prompt":"Sky","negativePrompt":"Clouds","modelId":%d,"model":"Klein","purpose":"FLUX_3_KLEIN_BASE","params":{
                   "width":640,"height":384,"steps":12,"shift":14.5,"guidanceScale":1,"seed":0}},
                 "imageReferences":["first","second"]},
                {"role":"assistant","content":"Remix","imagePng":"iVBORw0KGgo=",
                 "imageDetails":{"prompt":"Remix","purpose":"FLUX_2_KLEIN","imageToImage":true},
                 "imageReferences":["source"]}]}
                """.formatted(modelId));
        assertEquals(modelId, state.at("/messages/1/imageDetails/modelId").asLong());
        mvc.perform(delete("/v1/model-entries/" + modelId)).andExpect(status().isNoContent());
        final String path = "/v1/chat-states/" + state.get("id").asLong();
        final JsonNode restored = json.readTree(mvc.perform(post(path + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].imagePng").doesNotExist())
                .andExpect(jsonPath("$.messages[0].imageDetails").doesNotExist())
                .andExpect(jsonPath("$.messages[1].imageDetails.prompt").value("Sky"))
                .andExpect(jsonPath("$.messages[1].imageDetails.model").value("Klein"))
                .andExpect(jsonPath("$.messages[1].imageDetails.purpose").value("FLUX_3_KLEIN_BASE"))
                .andExpect(jsonPath("$.messages[1].imageDetails.negativePrompt").value("Clouds"))
                .andExpect(jsonPath("$.messages[1].imageDetails.params.capacity").value(32768))
                .andExpect(jsonPath("$.messages[1].imageDetails.params.width").value(640))
                .andExpect(jsonPath("$.messages[1].imageDetails.params.seed").value(0))
                .andExpect(jsonPath("$.messages[1].imageReferences[0]").value("first"))
                .andExpect(jsonPath("$.messages[1].imageReferences[1]").value("second"))
                .andExpect(jsonPath("$.messages[1].imagePng").value("iVBORw0KGgo="))
                .andExpect(jsonPath("$.messages[2].imageDetails.imageToImage").value(true))
                .andExpect(jsonPath("$.messages[2].imageReferences[0]").value("source"))
                .andReturn().getResponse().getContentAsString());
        final long restoredId = restored.at("/modelEntries/0/id").asLong();
        assertNotEquals(modelId, restoredId);
        assertEquals(restoredId, restored.at("/messages/1/imageDetails/modelId").asLong());
        mvc.perform(delete(path)).andExpect(status().isNoContent());
    }

    /** Verifies saved transcripts restore the offsets and scores for each classified sentence. */
    @Test
    void restoresSentenceEmotions() throws Exception {
        final JsonNode state = saveState("""
                {"chatParams":{},"messages":[{"role":"assistant","content":"First reply. Second reply.",
                "sentenceEmotions":[{"start":0,"end":12,"scores":{"joy":78.3}},
                {"start":13,"end":26,"scores":{"sadness":95}}]}]}
                """);
        final String path = "/v1/chat-states/" + state.get("id").asLong();
        mvc.perform(post(path + "/restore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[0].start").value(0))
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[0].end").value(12))
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[0].scores.joy").value(78.3))
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[1].start").value(13))
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[1].end").value(26))
                .andExpect(jsonPath("$.messages[0].sentenceEmotions[1].scores.sadness").value(95.0));
        mvc.perform(delete(path)).andExpect(status().isNoContent());
    }

    /** @throws Exception if summary configuration or transcript groups fail to round-trip */
    @Test
    void restoresSummarySettingsAndOriginalMessageGroups() throws Exception {
        final long chat = registerModel("Main chat", "summary-test-chat", "CHAT");
        final long summary = registerModel("Summarizer", "summary-test-model", "SUMMARY");
        final String summaryModel = "/v1/model-entries/" + summary;
        final String mediaType = PatchOperation.MEDIA_TYPE;
        mvc.perform(patchSettings(summaryModel, "/summaryParams", """
                {"role":"assistant","triggerPercent":68,"batchPercent":22,"includePrevious":false,
                 "lastUserMessage":"Preserve dates"}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summaryParams.triggerPercent").value(68))
                .andExpect(jsonPath("$.summaryParams.batchPercent").value(22))
                .andExpect(jsonPath("$.summaryParams.lastUserMessage").value("Preserve dates"));
        mvc.perform(patch("/v1/feature-slots").contentType(mediaType).content("""
                [{"op":"replace","path":"/summaryModelId","value":%d},
                  {"op":"replace","path":"/loadOrder","value":"ENCODERS_FIRST"}]
                """.formatted(summary)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summaryModelId").value(summary));

        final JsonNode state = saveState("""
                {"modelEntryId":%d,"chatParams":{},
                  "messages":[{"role":"system","content":"System prompt"},
                    {"role":"user","content":"Original one"},{"role":"assistant","content":"Original two"},
                    {"role":"user","content":"Recent"}],
                  "summaries":[{"content":"Edited summary","messageIndexes":[1,2],
                    "details":{"modelId":%d,"model":"Summarizer","batchPercent":22,"contextPercent":24.5}},
                    {"content":"Unassigned summary","messageIndexes":[]}]}
                """.formatted(chat, summary));
        final String path = "/v1/chat-states/" + state.get("id").asLong();
        mvc.perform(patchSettings(summaryModel, "/summaryParams", """
                {"triggerPercent":80,"batchPercent":30,"lastUserMessage":""}
                """)).andExpect(status().isOk());
        mvc.perform(post(path + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.summaryRole").doesNotExist())
                .andExpect(jsonPath("$.configuration.featureSlots.summaryModelId").value(summary))
                .andExpect(jsonPath("$.configuration.featureSlots.loadOrder").value("ENCODERS_FIRST"))
                .andExpect(jsonPath("$.modelEntries[1].summaryParams.role").value("assistant"))
                .andExpect(jsonPath("$.modelEntries[1].summaryParams.includePrevious").value(false))
                .andExpect(jsonPath("$.modelEntries[1].summaryParams.triggerPercent").value(68))
                .andExpect(jsonPath("$.modelEntries[1].summaryParams.batchPercent").value(22))
                .andExpect(jsonPath("$.modelEntries[1].summaryParams.lastUserMessage").value("Preserve dates"))
                .andExpect(jsonPath("$.summaries[0].content").value("Edited summary"))
                .andExpect(jsonPath("$.summaries[0].details.modelId").value(summary))
                .andExpect(jsonPath("$.summaries[0].details.model").value("Summarizer"))
                .andExpect(jsonPath("$.summaries[0].details.batchPercent").value(22))
                .andExpect(jsonPath("$.summaries[0].details.contextPercent").value(24.5))
                .andExpect(jsonPath("$.summaries[0].messageIndexes[0]").value(1))
                .andExpect(jsonPath("$.summaries[0].messageIndexes[1]").value(2))
                .andExpect(jsonPath("$.summaries[1].content").value("Unassigned summary"))
                .andExpect(jsonPath("$.summaries[1].details").doesNotExist())
                .andExpect(jsonPath("$.summaries[1].messageIndexes").isEmpty())
                .andExpect(jsonPath("$.messages[2].content").value("Original two"));
        mvc.perform(delete("/v1/model-entries/" + summary)).andExpect(status().isNoContent());
        mvc.perform(get("/v1/feature-slots")).andExpect(status().isOk())
                .andExpect(jsonPath("$.summaryModelId").isEmpty());
        final JsonNode restored = json.readTree(mvc.perform(post(path + "/restore")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        final long restoredId = restored.at("/configuration/featureSlots/summaryModelId").asLong();
        assertNotEquals(summary, restoredId);
        assertEquals(restoredId, restored.at("/summaries/0/details/modelId").asLong());
        mvc.perform(delete(path)).andExpect(status().isNoContent());
    }

    /**
     * @param slotsUrl working configuration endpoint
     * @param bert restored GoEmotions model ID
     * @param t5 restored T5 model ID
     * @param parler restored Parler model ID
     * @throws Exception if requesting the feature slots fails
     */
    private void assertRestoredFeatureSlots(final String slotsUrl, final long bert, final long t5, final long parler)
            throws Exception {
        mvc.perform(get(slotsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.t5ModelId").value(t5))
                .andExpect(jsonPath("$.ttsModelId").value(parler))
                .andExpect(jsonPath("$.encoderScope").value("PER_SENTENCE"))
                .andExpect(jsonPath("$.ttsScope").value("PER_RESPONSE"))
                .andExpect(jsonPath("$.loadOrder").value("ENCODERS_FIRST"));
    }

    /**
     * @param firstState first saved state's HTTP representation
     * @param second second registered model's original ID
     * @param firstPath first saved state's URL
     * @param secondState second saved state's HTTP representation
     * @throws Exception if looking up or deleting a saved state fails
     */
    private void verifySavedStateOwnershipAndDeletion(final JsonNode firstState, final long second,
            final String firstPath, final JsonNode secondState) throws Exception {
        final long firstStateId = firstState.get("id").asLong();
        assertEquals(5, jdbc.queryForObject("select count(*) from model_entry where snapshot_state_id = ?",
                Integer.class, firstStateId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from chat_state state join chat_flow_rule rule on rule.flow_id = state.chat_flow_id
                join model_entry model on model.id = rule.target_model_entry_id
                join feature_slots slots on slots.id = state.feature_slots_id
                where state.id = ? and state.chat_params_id is null and model.snapshot_state_id = state.id
                    and rule.rule_order = 0 and slots.tts_model_id is not null and slots.load_order = 'ENCODERS_FIRST'
                """, Integer.class, firstStateId));
        final long deletedSavedState = firstState.get("modelChatParams").get(Long.toString(second)).get("id").asLong();
        mvc.perform(delete(firstPath)).andExpect(status().isNoContent());
        assertFalse(chatParams.existsById(deletedSavedState));
        final long retainedProfile = secondState.at("/modelChatParams/" + second + "/id").asLong();
        assertEquals("Second prompt 2", chatParams.findById(retainedProfile).orElseThrow().getSystemMessage());
    }

    /** @throws Exception if the model or its rules cannot be requested */
    @Test
    void rejectsSpeechRulesOutsideThePercentageRange() throws Exception {
        final long modelId = registerModel("Parler test", "parler-test", "TTS");
        final String rulesUrl = "/v1/model-entries/" + modelId + "/tts-description-rules";
        final TtsDescriptionRuleSettings invalid = new TtsDescriptionRuleSettings(
                "Invalid.", List.of(new ChatFlowEmotionConditionSettings("fear", ChatFlowComparison.LT, 101.0, ChatFlowJoin.AND)));
        mvc.perform(patchSettings(rulesUrl, json.writeValueAsString(List.of(invalid))))
                .andExpect(status().isBadRequest());
        mvc.perform(get(rulesUrl)).andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(0));
    }

    /**
     * @param url settings resource
     * @param body field values or ordered list to apply
     * @return JSON Patch request
     * @throws Exception if fixture JSON is invalid
     */
    private MockHttpServletRequestBuilder patchSettings(final String url, final String body) throws Exception {
        return patchSettings(url, "", body);
    }

    /** @param url resource endpoint
     * @param base pointer to the nested object being edited
     * @param body updated fields
     * @return JSON Patch request
     * @throws Exception if constructing the patch fails */
    private MockHttpServletRequestBuilder patchSettings(final String url, final String base, final String body)
            throws Exception {
        final JsonNode value = json.readTree(body);
        final var operations = json.createArrayNode();
        if (value.isArray()) {
            patchRuleList(url, value, operations);
        } else {
            value.properties().forEach(field ->
                    operations.addObject().put("op", "replace").put("path", base + "/" + field.getKey())
                            .set("value", field.getValue()));
        }
        return patch(url).contentType(PatchOperation.MEDIA_TYPE).content(json.writeValueAsString(operations));
    }

    /**
     * @param url rule resource
     * @param desired rules in priority order
     * @param operations patch document being built
     * @throws Exception if reading the existing rules fails
     */
    private void patchRuleList(final String url, final JsonNode desired, final ArrayNode operations) throws Exception {
        final JsonNode original = json.readTree(mvc.perform(get(url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("rules");
        final List<JsonNode> current = new ArrayList<>();
        original.forEach(current::add);
        operations.addObject().put("op", "test").put("path", "/rules").set("value", original);
        for (int index = 0; index < desired.size(); index++) {
            final ObjectNode rule = (ObjectNode) desired.get(index);
            final String path = "/rules/" + index;
            final JsonNode id = rule.remove("id");
            if (id == null || id.isNull()) {
                operations.addObject().put("op", "add").put("path", path).set("value", rule);
                current.add(index, rule);
                continue;
            }
            int oldIndex = index;
            while (oldIndex < current.size() && !id.equals(current.get(oldIndex).get("id"))) {
                oldIndex++;
            }
            if (oldIndex != index) {
                operations.addObject().put("op", "move").put("from", "/rules/" + oldIndex).put("path", path);
                current.add(index, current.remove(oldIndex));
            }
            rule.properties().forEach(field -> operations.addObject().put("op", "replace")
                    .put("path", path + "/" + field.getKey()).set("value", field.getValue()));
        }
        for (int index = current.size() - 1; index >= desired.size(); index--) {
            operations.addObject().put("op", "remove").put("path", "/rules/" + index);
        }
    }

    /** @param savedState response from saving a state
     * @param path property under test
     * @param value expected value */
    private static void assertSavedStateValue(final JsonNode savedState, final String path, final Object value) {
        new JsonPathExpectationsHelper(path).assertValue(savedState.toString(), value);
    }

    /**
     * @param body save request JSON
     * @return saved state
     * @throws Exception if saving fails
     */
    private JsonNode saveState(final String body) throws Exception {
        return json.readTree(mvc.perform(post("/v1/chat-states").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    /**
     * Saves model defaults and checks that editing those defaults leaves the saved state intact.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    void savesOrderedStatesWithIndependentModelSettings() throws Exception {
        mvc.perform(get("/v1/model-entries/selection"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modelEntryId").isEmpty());
        final String modelBody = """
                {"label":"Test model","path":"/models/test.gguf","gpuLayers":0,"purpose":"CHAT"}
                """;
        final String model = mvc.perform(post("/v1/model-entries")
                .contentType(MediaType.APPLICATION_JSON).content(modelBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").value("Test model"))
                .andReturn().getResponse().getContentAsString();
        final long modelId = json.readTree(model).get("id").asLong();
        final String modelUrl = "/v1/model-entries/" + modelId;

        mvc.perform(patchSettings(modelUrl + "/chat-params", """
                        {"temperature":0.6,"systemMessage":"Model instructions","scratchPad":"Model notes"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modelEntryId").value(modelId))
                .andExpect(jsonPath("$.systemMessage").value("Model instructions"))
                .andExpect(jsonPath("$.scratchPad").value("Model notes"));

        final String state = mvc.perform(post("/v1/chat-states")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"modelEntryId":%d,"chatParams":{"temperature":0.6,"scratchPad":"Draft"},
                        "messages":[{"role":"system","content":"Prompt"},
                        {"id":99,"role":"user","content":"First"},
                        {"id":1,"role":"assistant","content":"Second"}]}
                        """.formatted(modelId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.chatParams.messages").doesNotExist())
                .andExpect(jsonPath("$.chatParams.modelEntryId").value(modelId))
                .andReturn().getResponse().getContentAsString();
        final String stateId = json.readTree(state).get("id").asText();
        final String year = json.readTree(state).get("timestamp").asText().substring(0, 4);
        mvc.perform(get("/v1/chat-states").param("year", year))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(Integer.parseInt(stateId)));

        mvc.perform(patchSettings(modelUrl + "/chat-params", "{\"temperature\":0.9}"))
                .andExpect(status().isOk());
        mvc.perform(get(modelUrl + "/chat-params"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temperature").value(0.9))
                .andExpect(jsonPath("$.systemMessage").value("Model instructions"))
                .andExpect(jsonPath("$.scratchPad").value("Model notes"));

        mvc.perform(patchSettings(modelUrl, """
                        {"label":"Renamed model","path":"/models/replacement.gguf","gpuLayers":16,"purpose":"CHAT"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(modelId))
                .andExpect(jsonPath("$.path").value("/models/replacement.gguf"))
                .andExpect(jsonPath("$.gpuLayers").value(16));

        final JsonNode savedState = json.readTree(state);
        assertSavedStateValue(savedState, "$.chatParams.modelEntryId", modelId);
        assertSavedStateValue(savedState, "$.chatParams.temperature", 0.6);
        assertSavedStateValue(savedState, "$.chatParams.scratchPad", "Draft");
        assertSavedStateValue(savedState, "$.messages[0].content", "Prompt");
        assertSavedStateValue(savedState, "$.messages[1].content", "First");
        assertSavedStateValue(savedState, "$.messages[2].content", "Second");
        mvc.perform(get("/v1/chat/states").param("id", stateId))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/v1/chat-states/" + stateId))
                .andExpect(status().isNoContent());
        mvc.perform(post("/v1/chat-states/" + stateId + "/restore")).andExpect(status().isNotFound());
        mvc.perform(get(modelUrl + "/chat-params"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temperature").value(0.9))
                .andExpect(jsonPath("$.systemMessage").value("Model instructions"))
                .andExpect(jsonPath("$.scratchPad").value("Model notes"));

        mvc.perform(patchSettings(modelUrl + "/chat-params", """
                        {"systemMessage":"","scratchPad":""}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get(modelUrl + "/chat-params"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemMessage").value(""))
                .andExpect(jsonPath("$.scratchPad").value(""));
    }

    /**
     * Verifies explicit speech assignments, including edits and turning stages off.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    void savesSelectedSpeechModelWhenThereAreMultipleCandidates() throws Exception {
        final long first = registerModel("First Parler", "first-parler", "TTS");
        final long second = registerModel("Second Parler", "second-parler", "TTS");
        final long bert = registerModel("GoEmotions", "goemotions", "BERT_ENCODER");
        final String slotsUrl = "/v1/feature-slots";

        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.ttsModel").doesNotExist())
                .andExpect(jsonPath("$.ttsModelId").value(first));
        mvc.perform(patchSettings(slotsUrl, """
                        {"bertModelId":%d,"t5ModelId":null,"ttsModelId":%d}
                        """.formatted(bert, second)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ttsModelId").value(second));
        mvc.perform(get("/v1/model-entries/speech-flow"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(put("/v1/model-entries/speech-flow").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(patchSettings(slotsUrl, """
                        {"ttsModelId":%d}
                        """.formatted(bert)))
                .andExpect(status().isBadRequest());

        final String secondUrl = "/v1/model-entries/" + second;
        mvc.perform(patchSettings(secondUrl, """
                        {"label":"Second Parler","path":"/models/second-parler.gguf","gpuLayers":18,"purpose":"TTS"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpuLayers").value(18));

        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").value(second));

        mvc.perform(patchSettings(secondUrl, """
                        {"label":"Second Parler","path":"/models/second-parler.gguf","gpuLayers":18,"purpose":"CHAT"}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").isEmpty());

        mvc.perform(patchSettings(slotsUrl, """
                        {"bertModelId":null,"t5ModelId":null,"ttsModelId":null}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").isEmpty())
                .andExpect(jsonPath("$.ttsModelId").isEmpty());
    }

    /**
     * Deletes model defaults and flow references while leaving saved states readable.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    void removesRegistrationsAndPreservesSavedStates() throws Exception {
        final long chat = registerModel("Chat model", "chat", "CHAT");
        final long bert = registerModel("GoEmotions", "goemotions", "BERT_ENCODER");
        final long tts = registerModel("Parler", "parler", "TTS");
        final String chatUrl = "/v1/model-entries/" + chat;
        final String slotsUrl = "/v1/feature-slots";
        final String defaults = mvc.perform(patchSettings(chatUrl + "/chat-params", """
                        {"temperature":0.8}
                        """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        final long defaultsId = json.readTree(defaults).get("id").asLong();

        final String state = mvc.perform(post("/v1/chat-states")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"modelEntryId":%d,"chatParams":{"temperature":0.4},
                        "messages":[{"role":"user","content":"Keep this prompt"}]}
                        """.formatted(chat)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        final String stateId = json.readTree(state).get("id").asText();
        mvc.perform(patchSettings(slotsUrl, """
                        {"bertModelId":%d,"ttsModelId":%d}
                        """.formatted(bert, tts)))
                .andExpect(status().isOk());

        mvc.perform(delete(chatUrl)).andExpect(status().isNoContent());
        mvc.perform(get(chatUrl + "/chat-params")).andExpect(status().isNotFound());
        assertFalse(chatParams.existsById(defaultsId));

        mvc.perform(delete("/v1/model-entries/" + tts)).andExpect(status().isNoContent());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").isEmpty());
        mvc.perform(post("/v1/chat-states/" + stateId + "/restore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.temperature").value(0.4))
                .andExpect(jsonPath("$.messages[0].content").value("Keep this prompt"));
    }

    /**
     * Saves, reorders, edits, and removes rules without losing their condition order.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    void savesChatFlowRulesInPriorityOrder() throws Exception {
        final long first = registerModel("First chat", "first-chat", "CHAT");
        final long second = registerModel("Second chat", "second-chat", "CHAT");
        final long bert = registerModel("GoEmotions", "go-emotions", "BERT_ENCODER");
        final List<Long> previousModels = List.of(
                first, second);
        final List<ChatFlowEmotionConditionSettings> emotions = List.of(
                new ChatFlowEmotionConditionSettings("anger", ChatFlowComparison.GT, 30.0, ChatFlowJoin.AND),
                new ChatFlowEmotionConditionSettings("curiosity", ChatFlowComparison.GTE, 17.5, ChatFlowJoin.AND),
                new ChatFlowEmotionConditionSettings("joy", ChatFlowComparison.LTE, 5.0, ChatFlowJoin.OR));
        final ChatFlowRuleSettings firstRule = new ChatFlowRuleSettings(null, previousModels, emotions, second);
        final ChatFlowRuleSettings nextRule = new ChatFlowRuleSettings(null, List.of(),
                List.of(new ChatFlowEmotionConditionSettings("neutral", ChatFlowComparison.EQ, 50.0, ChatFlowJoin.AND)), first);

        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(0));
        final ChatFlowRuleSettings[] saved = saveRules(List.of(firstRule, nextRule));
        jdbc.update("""
                update chat_flow_model_condition set join_operator = 'AND' where id in (
                    select condition_id from chat_flow_rule_previous_models where rule_id = ?
                )
                """, saved[0].id());
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].previousModels[0]").value(first))
                .andExpect(jsonPath("$.rules[0].previousModels[1]").value(second));

        final ChatFlowRuleSettings edited = new ChatFlowRuleSettings(saved[0].id(), previousModels,
                List.of(emotions.get(2), emotions.get(0), emotions.get(1)), second);
        saveRules(List.of(saved[1], edited));
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rules[0].id").value(saved[1].id()))
                .andExpect(jsonPath("$.rules[1].id").value(saved[0].id()))
                .andExpect(jsonPath("$.rules[1].emotions[0].category").value("joy"))
                .andExpect(jsonPath("$.rules[1].emotions[2].threshold").value(17.5));

        final ChatFlowRuleSettings invalid = new ChatFlowRuleSettings(null, previousModels, emotions, bert);
        mvc.perform(patchSettings("/v1/chat-flow", json.writeValueAsString(List.of(invalid))))
                .andExpect(status().isBadRequest());
        final ChatFlowRuleSettings[] remaining = saveRules(List.of(edited));
        assertEquals(edited, remaining[0]);
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(1));

        mvc.perform(delete("/v1/model-entries/" + second)).andExpect(status().isNoContent());
        assertEquals(edited, saveRules(List.of(edited))[0]);
        saveRules(List.of());
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(0));
    }

    /**
     * Stores a rule list over HTTP and decodes the returned IDs.
     *
     * @param rules ordered rules
     * @return saved rules
     * @throws Exception if saving fails
     */
    private ChatFlowRuleSettings[] saveRules(final List<ChatFlowRuleSettings> rules) throws Exception {
        final String response = mvc.perform(patchSettings("/v1/chat-flow", json.writeValueAsString(rules)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.treeToValue(json.readTree(response).get("rules"), ChatFlowRuleSettings[].class);
    }

    /**
     * Creates a catalog model through the public API.
     *
     * @param label display name
     * @param filename GGUF filename without extension
     * @param purpose model role
     * @return assigned catalog ID
     * @throws Exception if an HTTP request fails
     */
    private long registerModel(final String label, final String filename, final String purpose) throws Exception {
        final String model = mvc.perform(post("/v1/model-entries")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"label":"%s","path":"/models/%s.gguf","gpuLayers":0,"purpose":"%s"}
                        """.formatted(label, filename, purpose)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(model).get("id").asLong();
    }
}
