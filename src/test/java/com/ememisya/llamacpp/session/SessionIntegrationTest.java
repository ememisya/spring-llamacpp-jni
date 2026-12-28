package com.ememisya.llamacpp.session;

import com.ememisya.llamacpp.service.LlamaCppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Signed-in browser isolation with real Spring scopes, H2, HTTP leases and JNI workers. */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:session-tests",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false"})
@AutoConfigureMockMvc
class SessionIntegrationTest {
    /** Test browser. */
    @Autowired
    private MockMvc mvc;
    /** Server-side ownership bookkeeping. */
    @Autowired
    private SessionDirectory directory;
    /** Reads assigned identifiers. */
    @Autowired
    private ObjectMapper json;

    /**
     * @param name name to claim
     * @return new HTTP cookie
     * @throws Exception on request errors
     */
    private MockHttpSession login(final String name) throws Exception {
        return (MockHttpSession) mvc.perform(post("/v1/session").contentType("application/json")
                .content(json.writeValueAsBytes(new SessionController.Login(name))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    /**
     * @param session browser owner
     * @param label model display name
     * @return assigned model ID
     * @throws Exception on request errors
     */
    private long model(final MockHttpSession session, final String label) throws Exception {
        final String body = """
                {"label":"%s","path":"src/native/llama.cpp/models/ggml-vocab-bert-bge.gguf","purpose":"CHAT","gpuLayers":0}
                """.formatted(label);
        return json.readTree(mvc.perform(post("/v1/model-entries").session(session).contentType("application/json").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    /** @throws Exception on request errors */
    @Test
    void requiresAnExplicitNameAndRevokesTheOldBrowser() throws Exception {
        mvc.perform(get("/v1/model-entries")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/session").contentType("application/json").content("{\"username\":\"   \"}"))
                .andExpect(status().isBadRequest());
        final var first = login("Ada");
        final var second = login("Blaise");
        final var workspace = directory.lookup(first, false);
        assertNotNull(workspace);
        assertNotSame(workspace, directory.lookup(second, false));
        mvc.perform(put("/v1/session/browser").session(first).contentType("application/json")
                .content("{\"messages\":[]}")).andExpect(status().isOk());
        mvc.perform(put("/v1/session/browser").session(first).contentType("application/json")
                .content("{\"preferences\":{\"assistantName\":\"Alex\"}}")).andExpect(status().isOk());
        final var replacement = login(" ada ");
        assertTrue(first.isInvalid());
        assertSame(workspace, directory.lookup(replacement, false));
        mvc.perform(get("/v1/session/browser").session(replacement))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages").isArray())
                .andExpect(jsonPath("$.preferences.assistantName").value("Alex"));
        mvc.perform(delete("/v1/session").session(second).header("X-Workspace", workspace.id))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/v1/session").session(replacement)).andExpect(status().isOk());
        assertTrue(replacement.isInvalid());
        assertFalse(second.isInvalid());
        second.invalidate();
    }

    /** @throws Exception on request errors */
    @Test
    void sharedSaveRestoresLocalRegistrationsAndPortraitsWithoutTakingTheUsername() throws Exception {
        final var one = login("FirstOwner");
        final var two = login("SecondOwner");
        final long original = model(one, "Writer");
        model(two, "Other");
        mvc.perform(get("/v1/model-entries/{id}/chat-params", original).session(two)).andExpect(status().isNotFound());
        final var jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpg", jpeg);
        final String portrait = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg.toByteArray());
        final var save = mvc.perform(post("/v1/chat-states").session(one).contentType("application/json").content("""
                {"chatParams":{},"modelEntryId":%d,"messages":[],"preferences":{"locale":"en","theme":"dark",
                 "audioVolume":0.5,"displayName":"River","assistantName":"Echo","userAvatar":"%s","assistantAvatar":"%s"}}
                """.formatted(original, portrait, portrait))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertFalse(save.contains("FirstOwner"));
        final long state = json.readTree(save).get("id").asLong();
        final String restore = mvc.perform(post("/v1/chat-states/{id}/restore", state).session(two))
                .andExpect(status().isOk()).andExpect(jsonPath("$.preferences.assistantName").value("Echo"))
                .andExpect(jsonPath("$.preferences.displayName").value("River"))
                .andExpect(jsonPath("$.preferences.userAvatar").value(portrait))
                .andExpect(jsonPath("$.preferences.assistantAvatar").value(portrait))
                .andReturn().getResponse().getContentAsString();
        final long copy = json.readTree(restore).get("modelEntryId").asLong();
        assertTrue(copy != original);
        mvc.perform(delete("/v1/model-entries/{id}", copy).session(two)).andExpect(status().isNoContent());
        mvc.perform(get("/v1/model-entries").session(one)).andExpect(jsonPath("$[0].id").value(original));
        mvc.perform(get("/v1/session").session(two)).andExpect(jsonPath("$.username").value("SecondOwner"));
        one.invalidate();
        two.invalidate();
    }

    /** @throws Exception if a browser status or login request fails */
    @Test
    void checksIdentityWithoutStartingOrRenamingAWorkspace() throws Exception {
        mvc.perform(get("/v1/session")).andExpect(status().isOk())
                .andExpect(result -> assertTrue(result.getRequest().getSession(false) == null));
        final var session = login("Active");
        final var owner = directory.lookup(session, false);
        mvc.perform(post("/v1/session").session(session).contentType("application/json").content("{\"username\":\"active\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(owner.id.toString()));
        mvc.perform(post("/v1/session").session(session).contentType("application/json").content("{\"username\":\"Other\"}"))
                .andExpect(status().isConflict());
        final Object lease = session.getAttribute(SessionDirectory.class.getName());
        ReflectionTestUtils.setField(lease, "activity", System.nanoTime() - 3700_000_000_000L);
        mvc.perform(get("/v1/model-entries").session(session).header("X-Workspace", owner.id)).andExpect(status().isOk());
        directory.expire();
        assertSame(owner, directory.lookup(session, false));
        session.invalidate();
    }

    /** @throws Exception on request errors */
    @Test
    void transfersTheLiveWorkerAndReleasesItOnEndAndTimeout() throws Exception {
        assumeTrue(getClass().getResource("/" + System.mapLibraryName("llama_jni")) != null);
        final var a = login("CPU-A");
        final var b = login("CPU-B");
        final long id = model(a, "Tokenizer");
        final var worker = countTokens(a, id);
        final long otherId = model(b, "Other tokenizer");
        final var original = countTokens(b, otherId);
        final var instance = (LlamaCppService) directory.lookup(b, false).get("scopedTarget.llamaCppService", () -> null);
        original.destroyForcibly().waitFor();
        org.awaitility.Awaitility.await().until(instance::retired);
        final var other = countTokens(b, otherId);
        final var takeover = login("CPU-A");
        assertSame(worker, countTokens(takeover, id));
        mvc.perform(delete("/v1/session").session(takeover)).andExpect(status().isOk());
        assertFalse(worker.isAlive());
        assertTrue(other.isAlive());
        // Simulate the last useful request having completed over one hour ago.
        final Object lease = b.getAttribute(SessionDirectory.class.getName());
        ReflectionTestUtils.setField(lease, "activity", System.nanoTime() - 3700_000_000_000L);
        directory.expire();
        assertTrue(b.isInvalid());
        assertFalse(other.isAlive());
    }

    /**
     * @param session active HTTP client
     * @param id model registration
     * @return the process that handled the tokenizer and classifier
     * @throws Exception on request errors
     */
    private Process countTokens(final MockHttpSession session, final long id) throws Exception {
        mvc.perform(post("/v1/chat/token-count").session(session).contentType("application/json")
                .content("""
                        {"modelEntryId":%d,"chatParams":{},"messages":[{"role":"user","content":"Hello"}]}
                        """.formatted(id))).andExpect(status().isOk());
        final String settings = mvc.perform(get("/v1/application-settings").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(post("/v1/chat/turns/{id}/classifiers/0", UUID.randomUUID()).session(session)
                .header("X-Chat-Server", json.readTree(settings).get("serverId").asText())
                .contentType("application/json").content(json.writeValueAsBytes(java.util.Map.of("embeddings", new float[1][768]))))
                .andExpect(status().isOk());
        final var workspace = directory.lookup(session, false);
        final var backend = (LlamaCppService) workspace.get("scopedTarget.llamaCppService", () -> null);
        final var worker = ReflectionTestUtils.getField(backend, "worker");
        final var child = (Process) ReflectionTestUtils.getField(worker, "child");
        assertTrue(child.isAlive());
        return child;
    }
}
