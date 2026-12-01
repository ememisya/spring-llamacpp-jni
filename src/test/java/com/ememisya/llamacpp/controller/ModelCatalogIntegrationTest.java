package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.ChatFlowRuleSettings;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowComparison;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowEmotionCondition;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowJoin;
import com.ememisya.llamacpp.model.ChatFlowRuleSettings.ChatFlowModelCondition;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies the model catalog and state snapshots through HTTP and H2 together. */
@SpringBootTest(properties = {
    "llama.enabled=false",
    "spring.datasource.url=jdbc:h2:mem:model-catalog-integration",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.open-in-view=false"
})
@AutoConfigureMockMvc
class ModelCatalogIntegrationTest {

    /** HTTP test client. */
    @Autowired
    private MockMvc mvc;

    /** Parses assigned database identifiers. */
    @Autowired
    private ObjectMapper json;

    /** Reads reusable parameters to verify cleanup after deletion. */
    @Autowired
    private ChatParamsRepository chatParams;

    /** Recreates legacy model connectors for the compatibility check. */
    @Autowired
    private JdbcTemplate jdbc;

    /** @throws Exception if an HTTP request fails */
    @Test
    @DirtiesContext
    void restoresEveryModelAndFeatureFromTheSameSnapshot() throws Exception {
        final long first = registerModel("First chat", "first-chat", "CHAT");
        final long second = registerModel("Second chat", "second-chat", "CHAT");
        final long bert = registerModel("GoEmotions", "go-emotions", "BERT_ENCODER");
        final long t5 = registerModel("T5", "t5", "T5_ENCODER");
        final long parler = registerModel("Parler", "parler", "TTS");
        final String slotsUrl = "/v1/model-entries/feature-slots";
        final String modelParamsUrl = "/v1/model-entries/" + second + "/chat-params";
        final String bertParamsUrl = "/v1/model-entries/" + bert + "/chat-params";
        final String t5ParamsUrl = "/v1/model-entries/" + t5 + "/chat-params";
        final String parlerParamsUrl = "/v1/model-entries/" + parler + "/chat-params";
        mvc.perform(get(bertParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512));
        mvc.perform(get(t5ParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(512));
        mvc.perform(get(parlerParamsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contextSize").value(4096))
                .andExpect(jsonPath("$.maxTokens").value(0));
        mvc.perform(put(bertParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":512,"batchSize":256,"uBatchSize":64}
                """)).andExpect(status().isOk());
        mvc.perform(put(t5ParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":256,"batchSize":128,"uBatchSize":32}
                """)).andExpect(status().isOk());
        mvc.perform(put(parlerParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":2048,"maxTokens":0,"ttsDescription":"A ${emotion} voice."}
                """)).andExpect(status().isOk());
        mvc.perform(put(modelParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"temperature":0.3,"systemMessage":"Second prompt 1","scratchPad":"Second notes 1",
                "bannedPhrases":["first phrase","second phrase"]}
                """)).andExpect(status().isOk());
        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"bertModelId":%d,"t5ModelId":%d,"ttsModelId":%d}
                """.formatted(bert, t5, parler))).andExpect(status().isOk());
        final ChatFlowEmotionCondition anger = new ChatFlowEmotionCondition(
                "anger", ChatFlowComparison.GT, 30.0, ChatFlowJoin.AND);
        final ChatFlowRuleSettings[] rules = saveRules(List.of(
                new ChatFlowRuleSettings(null, List.of(), List.of(anger), second),
                new ChatFlowRuleSettings(null, List.of(), List.of(anger), first)));

        final JsonNode firstState = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.2,"systemMessage":"First prompt 1",
                "scratchPad":"First notes 1"},"messages":[{"role":"user","content":"First conversation"},
                {"role":"assistant","content":"First reply","emotion":{"anger":42.5},
                "audio":["data:audio/wav;base64,AAA=","data:audio/wav;base64,AQI="]}]}
                """.formatted(first));
        mvc.perform(put(modelParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"temperature":0.6,"systemMessage":"Second prompt 2","scratchPad":"Second notes 2"}
                """)).andExpect(status().isOk());
        mvc.perform(put(bertParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":384,"batchSize":192,"uBatchSize":96}
                """)).andExpect(status().isOk());
        mvc.perform(put(t5ParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":512,"batchSize":256,"uBatchSize":128}
                """)).andExpect(status().isOk());
        mvc.perform(put(parlerParamsUrl).contentType(MediaType.APPLICATION_JSON).content("""
                {"contextSize":1024,"maxTokens":300,"ttsDescription":""}
                """)).andExpect(status().isOk());
        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        saveRules(List.of(rules[1], rules[0]));
        final JsonNode secondState = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.8,"systemMessage":"First prompt 2",
                "scratchPad":"First notes 2"},"messages":[]}
                """.formatted(first));

        final String firstPath = "/v1/chat-states/" + firstState.get("id").asLong();
        final String secondPath = "/v1/chat-states/" + secondState.get("id").asLong();
        final String firstProfile = "$.modelChatParams['" + first + "']";
        final String secondProfile = "$.modelChatParams['" + second + "']";
        mvc.perform(get(firstPath)).andExpect(status().isOk())
                .andExpect(jsonPath("$.additionalChatParams").doesNotExist())
                .andExpect(jsonPath(firstProfile + ".systemMessage").value("First prompt 1"))
                .andExpect(jsonPath(firstProfile + ".scratchPad").value("First notes 1"))
                .andExpect(jsonPath(secondProfile + ".temperature").value(0.3))
                .andExpect(jsonPath(secondProfile + ".systemMessage").value("Second prompt 1"))
                .andExpect(jsonPath(secondProfile + ".scratchPad").value("Second notes 1"))
                .andExpect(jsonPath(secondProfile + ".bannedPhrases[1]").value("second phrase"))
                .andExpect(jsonPath("$.modelChatParams['" + parler + "'].contextSize").value(2048))
                .andExpect(jsonPath("$.modelChatParams['" + parler + "'].maxTokens").value(0))
                .andExpect(jsonPath("$.configuration.featureSlots.ttsModelId").value(parler))
                .andExpect(jsonPath("$.configuration.chatFlow[0].targetModelId").value(second))
                .andExpect(jsonPath("$.messages[0].content").value("First conversation"))
                .andExpect(jsonPath("$.messages[1].emotion.anger").value(42.5))
                .andExpect(jsonPath("$.messages[1].audio[1]").value("data:audio/wav;base64,AQI="));
        mvc.perform(get(secondPath)).andExpect(status().isOk())
                .andExpect(jsonPath(firstProfile + ".systemMessage").value("First prompt 2"))
                .andExpect(jsonPath(secondProfile + ".scratchPad").value("Second notes 2"))
                .andExpect(jsonPath("$.configuration.featureSlots.ttsModelId").isEmpty())
                .andExpect(jsonPath("$.configuration.chatFlow[0].targetModelId").value(first));

        final JsonNode fromRestored = saveState("""
                {"modelEntryId":%d,"chatParams":{"temperature":0.4,"systemMessage":"First prompt 3"},
                "modelChatParams":%s,"configuration":%s,"messages":[]}
                """.formatted(first, firstState.get("modelChatParams"), firstState.get("configuration")));
        mvc.perform(get("/v1/chat-states/" + fromRestored.get("id").asLong())).andExpect(status().isOk())
                .andExpect(jsonPath(firstProfile + ".systemMessage").value("First prompt 3"))
                .andExpect(jsonPath(secondProfile + ".systemMessage").value("Second prompt 1"))
                .andExpect(jsonPath("$.configuration.featureSlots.ttsModelId").value(parler))
                .andExpect(jsonPath("$.configuration.chatFlow[0].targetModelId").value(second));

        mvc.perform(delete("/v1/model-entries/" + second)).andExpect(status().isNoContent());
        mvc.perform(put("/v1/model-entries/" + first).contentType(MediaType.APPLICATION_JSON).content("""
                {"label":"Changed chat","path":"/different.gguf","gpuLayers":12,"purpose":"CHAT"}
                """)).andExpect(status().isOk());
        registerModel("Later registration", "later-model", "CHAT");
        final JsonNode restored = json.readTree(mvc.perform(post(firstPath + "/restore"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.modelEntryId").value(first))
                .andExpect(jsonPath("$.modelEntries[0].path").value("/models/first-chat.gguf"))
                .andExpect(jsonPath("$.modelEntries[0].gpuLayers").value(0))
                .andExpect(jsonPath("$.modelEntries[1].label").value("Second chat"))
                .andExpect(jsonPath("$.messages[1].emotion.anger").value(42.5))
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
                .andExpect(jsonPath("$.maxTokens").value(0))
                .andExpect(jsonPath("$.ttsDescription").value("A ${emotion} voice."));
        mvc.perform(get(slotsUrl)).andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.t5ModelId").value(t5))
                .andExpect(jsonPath("$.ttsModelId").value(parler));
        mvc.perform(get("/v1/chat-flow")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].targetModelId").value(restoredSecond));
        mvc.perform(post(secondPath + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath(firstProfile + ".systemMessage").value("First prompt 2"))
                .andExpect(jsonPath("$.configuration.featureSlots.ttsModelId").isEmpty())
                .andExpect(jsonPath("$.modelEntries[1].id").value(restoredSecond));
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
                .andExpect(jsonPath("$.maxTokens").value(300))
                .andExpect(jsonPath("$.ttsDescription").value(""));

        final long firstStateId = firstState.get("id").asLong();
        assertEquals(5, jdbc.queryForObject("select count(*) from model_entry where snapshot_state_id = ?",
                Integer.class, firstStateId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from chat_params_log state join chat_flow_rule rule on rule.flow_id = state.chat_flow_id
                join model_entry model on model.id = rule.target_model_entry_id
                join feature_slots slots on slots.id = state.feature_slots_id
                where state.id = ? and state.chat_params_id is null and model.snapshot_state_id = state.id
                    and rule.rule_order = 0 and slots.tts_model_id is not null
                """, Integer.class, firstStateId));
        final long deletedSnapshot = firstState.get("modelChatParams").get(Long.toString(second)).get("id").asLong();
        mvc.perform(delete(firstPath)).andExpect(status().isOk());
        assertFalse(chatParams.existsById(deletedSnapshot));
        mvc.perform(get(secondPath)).andExpect(status().isOk())
                .andExpect(jsonPath(secondProfile + ".systemMessage").value("Second prompt 2"));
    }

    /**
     * @param body save request JSON
     * @return saved snapshot
     * @throws Exception if saving fails
     */
    private JsonNode saveState(final String body) throws Exception {
        return json.readTree(mvc.perform(post("/v1/chat-states").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /**
     * Saves model defaults and checks that editing those defaults leaves the state snapshot intact.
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

        mvc.perform(put(modelUrl + "/chat-params").contentType(MediaType.APPLICATION_JSON)
                .content("""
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.messages").doesNotExist())
                .andExpect(jsonPath("$.chatParams.modelEntryId").value(modelId))
                .andReturn().getResponse().getContentAsString();
        final String stateId = json.readTree(state).get("id").asText();
        final String year = json.readTree(state).get("timestamp").asText().substring(0, 4);
        mvc.perform(get("/v1/chat-states/identifiers").param("year", year))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(Integer.parseInt(stateId)));

        mvc.perform(put(modelUrl + "/chat-params").contentType(MediaType.APPLICATION_JSON)
                .content("{\"temperature\":0.9}"))
                .andExpect(status().isOk());
        mvc.perform(get(modelUrl + "/chat-params"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temperature").value(0.9))
                .andExpect(jsonPath("$.systemMessage").value("Model instructions"))
                .andExpect(jsonPath("$.scratchPad").value("Model notes"));

        mvc.perform(put(modelUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"label":"Renamed model","path":"/models/replacement.gguf","gpuLayers":16,"purpose":"CHAT"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(modelId))
                .andExpect(jsonPath("$.path").value("/models/replacement.gguf"))
                .andExpect(jsonPath("$.gpuLayers").value(16));

        mvc.perform(get("/v1/chat-states/" + stateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.modelEntryId").value(modelId))
                .andExpect(jsonPath("$.chatParams.temperature").value(0.6))
                .andExpect(jsonPath("$.chatParams.scratchPad").value("Draft"))
                .andExpect(jsonPath("$.messages[0].content").value("Prompt"))
                .andExpect(jsonPath("$.messages[1].content").value("First"))
                .andExpect(jsonPath("$.messages[2].content").value("Second"));
        mvc.perform(get("/v1/chat/states").param("id", stateId))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/v1/chat-states/" + stateId))
                .andExpect(status().isOk());
        mvc.perform(get("/v1/chat-states/" + stateId)).andExpect(status().isNotFound());
        mvc.perform(get(modelUrl + "/chat-params"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temperature").value(0.9))
                .andExpect(jsonPath("$.systemMessage").value("Model instructions"))
                .andExpect(jsonPath("$.scratchPad").value("Model notes"));

        mvc.perform(put(modelUrl + "/chat-params").contentType(MediaType.APPLICATION_JSON)
                .content("""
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
    @DirtiesContext
    void savesSelectedSpeechModelWhenThereAreMultipleCandidates() throws Exception {
        final long first = registerModel("First Parler", "first-parler", "TTS");
        final long second = registerModel("Second Parler", "second-parler", "TTS");
        final long bert = registerModel("GoEmotions", "goemotions", "BERT_ENCODER");
        final String slotsUrl = "/v1/model-entries/feature-slots";

        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.ttsModel").doesNotExist())
                .andExpect(jsonPath("$.ttsModelId").value(first));
        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"bertModelId":%d,"t5ModelId":null,"ttsModelId":%d}
                        """.formatted(bert, second)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ttsModelId").value(second));
        mvc.perform(get("/v1/model-entries/speech-flow"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(put("/v1/model-entries/speech-flow").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"ttsModelId":%d}
                        """.formatted(bert)))
                .andExpect(status().isBadRequest());

        final String secondUrl = "/v1/model-entries/" + second;
        mvc.perform(put(secondUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"label":"Second Parler","path":"/models/second-parler.gguf","gpuLayers":18,"purpose":"TTS"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpuLayers").value(18));

        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").value(second));

        mvc.perform(put(secondUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"label":"Second Parler","path":"/models/second-parler.gguf","gpuLayers":18,"purpose":"CHAT"}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").isEmpty());

        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"bertModelId":null,"t5ModelId":null,"ttsModelId":null}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").isEmpty())
                .andExpect(jsonPath("$.ttsModelId").isEmpty());
    }

    /**
     * Deletes model defaults and flow references while leaving saved chat snapshots readable.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    @DirtiesContext
    void removesRegistrationsAndPreservesSavedStates() throws Exception {
        final long chat = registerModel("Chat model", "chat", "CHAT");
        final long bert = registerModel("GoEmotions", "goemotions", "BERT_ENCODER");
        final long tts = registerModel("Parler", "parler", "TTS");
        final String chatUrl = "/v1/model-entries/" + chat;
        final String slotsUrl = "/v1/model-entries/feature-slots";
        final String defaults = mvc.perform(put(chatUrl + "/chat-params")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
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
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        final String stateId = json.readTree(state).get("id").asText();
        mvc.perform(put(slotsUrl).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"bertModelId":%d,"ttsModelId":%d}
                        """.formatted(bert, tts)))
                .andExpect(status().isOk());

        mvc.perform(delete(chatUrl)).andExpect(status().isNoContent());
        mvc.perform(get(chatUrl + "/chat-params")).andExpect(status().isNotFound());
        assertFalse(chatParams.existsById(defaultsId));
        mvc.perform(get("/v1/chat-states/" + stateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chatParams.modelEntryId").value(chat))
                .andExpect(jsonPath("$.chatParams.temperature").value(0.4))
                .andExpect(jsonPath("$.messages[0].content").value("Keep this prompt"));

        mvc.perform(delete("/v1/model-entries/" + tts)).andExpect(status().isNoContent());
        mvc.perform(get(slotsUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bertModelId").value(bert))
                .andExpect(jsonPath("$.ttsModelId").isEmpty());
    }

    /**
     * Saves, reorders, edits, and removes rules without losing their condition order.
     *
     * @throws Exception if an HTTP request fails
     */
    @Test
    @DirtiesContext
    void savesChatFlowRulesInPriorityOrder() throws Exception {
        final long first = registerModel("First chat", "first-chat", "CHAT");
        final long second = registerModel("Second chat", "second-chat", "CHAT");
        final long bert = registerModel("GoEmotions", "go-emotions", "BERT_ENCODER");
        final List<ChatFlowModelCondition> previousModels = List.of(
                new ChatFlowModelCondition(first, ChatFlowJoin.AND), new ChatFlowModelCondition(second, ChatFlowJoin.OR));
        final List<ChatFlowEmotionCondition> emotions = List.of(
                new ChatFlowEmotionCondition("anger", ChatFlowComparison.GT, 30.0, ChatFlowJoin.AND),
                new ChatFlowEmotionCondition("curiosity", ChatFlowComparison.GTE, 17.5, ChatFlowJoin.AND),
                new ChatFlowEmotionCondition("joy", ChatFlowComparison.LTE, 5.0, ChatFlowJoin.OR));
        final ChatFlowRuleSettings firstRule = new ChatFlowRuleSettings(null, previousModels, emotions, second);
        final ChatFlowRuleSettings nextRule = new ChatFlowRuleSettings(null, List.of(),
                List.of(new ChatFlowEmotionCondition("neutral", ChatFlowComparison.EQ, 50.0, ChatFlowJoin.AND)), first);

        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        final ChatFlowRuleSettings[] saved = saveRules(List.of(firstRule, nextRule));
        jdbc.update("update chat_flow_rule_model set join_operator = 'AND' where rule_id = ?", saved[0].id());
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].previousModels[0].join").value("OR"))
                .andExpect(jsonPath("$[0].previousModels[1].join").value("OR"));

        final ChatFlowRuleSettings edited = new ChatFlowRuleSettings(saved[0].id(), previousModels,
                List.of(emotions.get(2), emotions.get(0), emotions.get(1)), second);
        saveRules(List.of(saved[1], edited));
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(saved[1].id()))
                .andExpect(jsonPath("$[1].id").value(saved[0].id()))
                .andExpect(jsonPath("$[1].previousModels[1].join").value("OR"))
                .andExpect(jsonPath("$[1].emotions[0].category").value("joy"))
                .andExpect(jsonPath("$[1].emotions[2].threshold").value(17.5));

        final ChatFlowRuleSettings invalid = new ChatFlowRuleSettings(null, previousModels, emotions, bert);
        mvc.perform(put("/v1/chat-flow").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(List.of(invalid))))
                .andExpect(status().isBadRequest());
        final ChatFlowRuleSettings[] remaining = saveRules(List.of(edited));
        assertEquals(edited, remaining[0]);
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));

        mvc.perform(delete("/v1/model-entries/" + second)).andExpect(status().isNoContent());
        assertEquals(edited, saveRules(List.of(edited))[0]);
        saveRules(List.of());
        mvc.perform(get("/v1/chat-flow"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    /**
     * Stores a rule list over HTTP and decodes the returned IDs.
     *
     * @param rules ordered rules
     * @return saved rules
     * @throws Exception if saving fails
     */
    private ChatFlowRuleSettings[] saveRules(final List<ChatFlowRuleSettings> rules) throws Exception {
        final String response = mvc.perform(put("/v1/chat-flow").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(rules)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readValue(response, ChatFlowRuleSettings[].class);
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
