package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.session.WorkspaceTest;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.domain.FluxParams;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.ScenePromptParams;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.model.ImageProgress;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import com.ememisya.llamacpp.repository.ChatParamsRepository;
import com.ememisya.llamacpp.repository.FeatureSlotsRepository;
import com.ememisya.llamacpp.repository.ModelEntryRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Exercises real slot resolution and image inference up to the JNI boundary. */
class ImagePipelineTest extends WorkspaceTest {
    /** Each registration gets a distinct, readable path. */
    @TempDir
    private Path directory;
    /** Working assignments, including encoders for other families. */
    private final FeatureSlots slots = new FeatureSlots();
    /** Native weights and image generation are simulated. */
    private final LlamaCpp bridge = mock(LlamaCpp.class);
    /** Service using the working catalog. */
    private LlamaCppService service;

    /** @throws IOException if model fixtures cannot be created */
    @BeforeEach
    void setUp() throws IOException {
        final var models = mock(ModelEntryRepository.class);
        final var assignments = mock(FeatureSlotsRepository.class);
        when(assignments.findByWorkspace("tester")).thenReturn(Optional.of(slots));
        service = new LlamaCppService(new ModelCatalogService(models, assignments, mock(ChatParamsRepository.class)));
        ReflectionTestUtils.setField(service, "llama", bridge);
        for (final var role : List.of(ModelPurpose.FLUX_CLIP, ModelPurpose.FLUX_T5, ModelPurpose.FLUX_MISTRAL,
                ModelPurpose.FLUX_QWEN, ModelPurpose.FLUX_ENCODER, ModelPurpose.FLUX_1_VAE, ModelPurpose.FLUX_VAE)) {
            FeatureSlot.fillAvailable(slots, entry(role));
        }
        slots.setScenePromptModel(entry(ModelPurpose.SCENE_PROMPT));
        slots.setFluxPup(entry(ModelPurpose.FLUX_PUP));
        final var profile = new ChatParams();
        profile.setSystemMessage("Expand only the caption");
        slots.getFluxPup().setDefaultChatParams(profile);
        when(bridge.generateImage(any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyFloat(),
                anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyFloat(), any(), anyFloat(), any(), any(),
                any(), any(), anyInt(), anyBoolean(), anyFloat(), any(), any())).thenReturn(new int[64 * 64]);
    }

    /** Release service resources even if an assertion fails. */
    @AfterEach
    void shutDown() {
        service.shutdown();
    }

    /**
     * @param purpose role for the file
     * @return independent catalog registration
     * @throws IOException if the file cannot be created
     */
    private ModelEntry entry(final ModelPurpose purpose) throws IOException {
        final Path file = Files.createFile(directory.resolve(purpose.name()));
        final var entry = new ModelEntry(purpose.name(), file.toString(), 0, purpose);
        ReflectionTestUtils.setField(entry, "id", (long) purpose.ordinal() + 1);
        return entry;
    }

    /** @return each transformer with both prompt sources and both upsampler settings */
    private static Stream<Arguments> pipelines() {
        final var cases = Stream.<Arguments>builder();
        for (final boolean draw : List.of(false, true)) {
            for (final boolean expand : List.of(false, true)) {
                cases.add(Arguments.of(ModelPurpose.FLUX_1, ModelPurpose.FLUX_T5, 1, draw, expand));
                cases.add(Arguments.of(ModelPurpose.FLUX_2, ModelPurpose.FLUX_MISTRAL, 2, draw, expand));
                cases.add(Arguments.of(ModelPurpose.FLUX_2_KLEIN, ModelPurpose.FLUX_QWEN, 2, draw, expand));
                cases.add(Arguments.of(ModelPurpose.FLUX_2_KLEIN_BASE, ModelPurpose.FLUX_QWEN, 2, draw, expand));
                cases.add(Arguments.of(ModelPurpose.FLUX, ModelPurpose.FLUX_ENCODER, 3, draw, expand));
                cases.add(Arguments.of(ModelPurpose.FLUX_3_KLEIN_BASE, ModelPurpose.FLUX_ENCODER, 3, draw, expand));
            }
        }
        return cases.build();
    }

    /**
     * @param transformer active image family
     * @param encoder expected text encoder
     * @param version native pipeline version
     * @param draw whether to obtain a prompt from the conversation
     * @param expand whether to assign the upsampler
     * @throws IOException if the transformer fixture cannot be created
     */
    @ParameterizedTest(name = "{0}, Draw Scene={3}, pUp={4}")
    @MethodSource("pipelines")
    void routesPositivePromptOnce(final ModelPurpose transformer, final ModelPurpose encoder, final int version,
            final boolean draw, final boolean expand) throws IOException {
        final var model = entry(transformer);
        slots.setFluxModel(model);
        model.setFluxParams(new FluxParams(64, 64, 4, 12, 4, 42));
        final var scene = slots.getScenePromptModel();
        final var pup = slots.getFluxPup();
        if (!expand) {
            slots.setFluxPup(null);
        }
        when(bridge.loadModel(scene.getPath(), 0)).thenReturn(10L);
        when(bridge.generateChat(eq(10L), any(), any(), isNull())).thenAnswer(call -> {
            final List<ChatMessage> messages = call.getArgument(2);
            assertEquals(List.of("At sea", "The harbor comes into view.", ScenePromptParams.defaults().imagePromptGenerationMessage()),
                    messages.stream().map(ChatMessage::getContent).toList());
            return "<think>notes</think> A lighthouse";
        });
        when(bridge.loadPromptUpsampler(pup.getPath(), 0)).thenReturn(20L);
        final String source = draw ? "A lighthouse" : "A sailboat";
        when(bridge.generateChat(eq(20L), any(), any(), isNull())).thenAnswer(call -> {
            final List<ChatMessage> messages = call.getArgument(2);
            assertEquals(List.of("Expand only the caption", source), messages.stream().map(ChatMessage::getContent).toList());
            assertEquals(List.of(ChatMessageRole.SYSTEM, ChatMessageRole.USER), messages.stream().map(ChatMessage::getRole).toList());
            return "<think>draft</think> " + source + " at dusk";
        });
        final String caption = expand ? source + " at dusk" : source;
        final String negative = transformer.isKleinBase() ? "fog" : null;
        final byte[] exclusions = negative == null ? null : negative.getBytes(StandardCharsets.UTF_8);
        final byte[] vae = path(version == 1 ? ModelPurpose.FLUX_1_VAE : ModelPurpose.FLUX_VAE);
        final byte[] clip = version == 1 ? path(ModelPurpose.FLUX_CLIP) : null;
        final int[] tokens = version == 1 ? ClipTokenizer.encode(caption) : null;
        final var context = List.of(new ChatMessage(ChatMessageRole.ASSISTANT, "The harbor comes into view."));
        final String prompt = draw ? service.generateScenePrompt(new ScenePromptRequest(context, "At sea")) : source;
        assertEquals(source, prompt);
        final var stages = new ArrayList<ImageProgress.Stage>();
        final var result = service.generateImage(new ImageRequest(prompt, negative, null, false),
                update -> stages.add(update.stage()));
        assertEquals(caption, result.prompt());
        assertTrue(result.imagePng().startsWith("iVBOR"));
        assertEquals(expand
                ? List.of(ImageProgress.Stage.PREPARING, ImageProgress.Stage.EXPANDING_PROMPT, ImageProgress.Stage.ENCODING)
                : List.of(ImageProgress.Stage.PREPARING, ImageProgress.Stage.ENCODING), stages);
        final var order = inOrder(bridge);
        // Neither prompt model may still be resident when FLUX starts.
        if (draw) {
            order.verify(bridge).loadModel(scene.getPath(), 0);
            order.verify(bridge).generateChat(eq(10L), any(), any(), isNull());
            order.verify(bridge).freeModel(10L);
        }
        if (expand) {
            order.verify(bridge).loadPromptUpsampler(pup.getPath(), 0);
            order.verify(bridge).generateChat(eq(20L), any(), any(), isNull());
            order.verify(bridge).freeModel(20L);
        }
        order.verify(bridge).generateImage(eq(path(encoder)), eq(path(transformer)), eq(vae), eq(caption.getBytes(StandardCharsets.UTF_8)),
                eq(64), eq(64), eq(4), eq(12f), eq(version == 3 ? 4096 : 512), eq(0), eq(0), eq(42), eq(version), eq(4f),
                isNull(), eq(1f), eq(clip), eq(tokens), any(), isNull(), eq(32768), eq(false), eq(0.75f), eq(exclusions), any());
        verifyNoMoreInteractions(bridge);
    }

    /**
     * @param role selected model
     * @return UTF-8 path expected by the native bridge
     */
    private byte[] path(final ModelPurpose role) {
        return directory.resolve(role.name()).toString().getBytes(StandardCharsets.UTF_8);
    }

    /** An assigned upsampler never supplies a missing scene model. */
    @Test
    void drawSceneRequiresItsOwnSlot() {
        slots.setScenePromptModel(null);
        final var request = new ScenePromptRequest(List.of(new ChatMessage(ChatMessageRole.USER, "At sea")), null);
        final var error = assertThrows(ResponseStatusException.class, () -> service.generateScenePrompt(request));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verifyNoInteractions(bridge);
    }

    /** @throws IOException if the transformer fixture cannot be created */
    @Test
    void cannotSubstituteSceneModelForUpsampler() throws IOException {
        slots.setFluxModel(entry(ModelPurpose.FLUX));
        slots.setFluxPup(slots.getScenePromptModel());
        final var error = assertThrows(ResponseStatusException.class,
                () -> service.generateImage(new ImageRequest("Sky", null, null, false), ignored -> { }));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verifyNoInteractions(bridge);
    }

    /** @throws IOException if the transformer fixture cannot be created */
    @Test
    void rejectsInvalidConditioningBeforeLoadingTheUpsampler() throws IOException {
        final var base = entry(ModelPurpose.FLUX_3_KLEIN_BASE);
        slots.setFluxModel(base);
        base.setFluxParams(new FluxParams(64, 64, 4, 12, 1, 42));
        assertThrows(IllegalArgumentException.class,
                () -> service.generateImage(new ImageRequest("Sky", "clouds", null, false), ignored -> { }));
        verifyNoInteractions(bridge);
    }

    /**
     * @param output empty caption or incomplete reasoning
     * @throws IOException if the transformer fixture cannot be created
     */
    @ParameterizedTest
    @ValueSource(strings = {"<think>unfinished", "<think>complete</think>   ", "  "})
    void stopsAndUnloadsWhenUpsamplerProducesNoCaption(final String output) throws IOException {
        slots.setFluxModel(entry(ModelPurpose.FLUX_2));
        slots.setScenePromptModel(null);
        when(bridge.loadPromptUpsampler(slots.getFluxPup().getPath(), 0)).thenReturn(20L);
        when(bridge.generateChat(eq(20L), any(), any(), isNull())).thenReturn(output);
        final var error = assertThrows(IllegalStateException.class,
                () -> service.generateImage(new ImageRequest("Sky", null, null, false), ignored -> { }));
        assertTrue(error.getMessage().contains("FLUX_PUP"));
        final var order = inOrder(bridge);
        order.verify(bridge).loadPromptUpsampler(slots.getFluxPup().getPath(), 0);
        order.verify(bridge).generateChat(eq(20L), any(), any(), isNull());
        order.verify(bridge).freeModel(20L);
        verifyNoMoreInteractions(bridge);
    }
}
