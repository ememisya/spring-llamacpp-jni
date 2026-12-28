package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.config.ChatTurnProperties;
import com.ememisya.llamacpp.domain.FluxParams;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.FeatureLoadOrder;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.ScenePromptParams;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.jni.SpeechOptions;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ImageProgress;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.SpeechModels;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import com.ememisya.llamacpp.model.SummaryRequest;
import com.ememisya.llamacpp.model.TtsStreamRequest;
import com.ememisya.llamacpp.model.TtsClipRequest;
import com.ememisya.llamacpp.domain.TtsParams;
import com.ememisya.llamacpp.domain.VoiceSample;
import com.ememisya.llamacpp.model.TtsStreamClip;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

/** Checks chat model routing across speech and completion calls. */
class LlamaCppServiceTest {

    /** Default full-clip decoding, with automatic overlap and no token penalty. */
    private static final SpeechOptions FULL_CLIP = new SpeechOptions.Codebooks(0, -1, 1.0f);

    /** Model catalog returned to the service. */
    private final ModelCatalogService catalog = mock(ModelCatalogService.class);

    /** Records calls to the native model. */
    private final LlamaCpp bridge = mock(LlamaCpp.class);

    /** Readable fixture paths for the mocked image backend. */
    private final Path fixture = Path.of("pom.xml");

    /** Backend under test. */
    private final LlamaCppService service = new LlamaCppService(catalog);

    /** Installs the bridge mock so the tests can verify which model receives the request. */
    @BeforeEach
    void replaceNativeBridge() {
        ReflectionTestUtils.setField(service, "llama", bridge);
    }

    /** Draw Scene uses its own profile and discards images and model reasoning. */
    @Test
    void generatesSceneCaptionFromConversation() {
        final var scene = model(21L, ModelPurpose.SCENE_PROMPT);
        scene.configure("Scene", fixture.toString(), 3, ModelPurpose.SCENE_PROMPT);
        final var profile = new ChatParams();
        scene.setScenePromptParams(new ScenePromptParams("Caption only: ${chatModelSystemMessage}", "Describe the scene"));
        profile.setSystemMessage("Unrelated chat setting");
        profile.setMaxTokens(333);
        when(catalog.requireScenePromptModel()).thenReturn(new ModelCatalogService.PromptModel(scene, profile));
        when(bridge.loadModel(scene.getPath(), 3)).thenReturn(21L);
        final var image = new ChatMessage(ChatMessageRole.ASSISTANT, "Previous image");
        image.setImagePng("png");
        final var request = new ScenePromptRequest(List.of(new ChatMessage(ChatMessageRole.SYSTEM, "Earlier context"),
                image, new ChatMessage(ChatMessageRole.USER, "Where are we?"),
                new ChatMessage(ChatMessageRole.ASSISTANT, "At sea.")), "Ship $1");
        when(bridge.generateChat(eq(21L), any(), any(), isNull())).thenAnswer(call -> {
            final List<ChatMessage> messages = call.getArgument(2);
            assertEquals(333, call.getArgument(1, ChatParams.class).getMaxTokens());
            assertEquals(List.of("Caption only: Ship $1\n\nEarlier context", "Where are we?", "At sea.", "Describe the scene"),
                    messages.stream().map(ChatMessage::getContent).toList());
            assertEquals(List.of(ChatMessageRole.SYSTEM, ChatMessageRole.USER, ChatMessageRole.ASSISTANT, ChatMessageRole.USER),
                    messages.stream().map(ChatMessage::getRole).toList());
            return "<think>reasoning</think>  A tall ship  ";
        }).thenReturn("<think>unfinished");
        assertEquals("A tall ship", service.generateScenePrompt(request));
        assertEquals("Caption only: ${chatModelSystemMessage}", scene.getScenePromptParams().systemMessage());
        assertEquals("Unrelated chat setting", profile.getSystemMessage());
        assertThrows(IllegalStateException.class, () -> service.generateScenePrompt(request));
        verify(bridge, times(2)).freeModel(21L);
        service.shutdown();
    }

    /**
     * The upsampler receives text alone. The initial image and adapter go to FLUX.
     * @param directory temporary model directory
     * @throws IOException if the input fixtures cannot be created
     */
    @Test
    void expandsOnlyTheCaptionForImageToImage(@TempDir final Path directory) throws IOException {
        final String path = fixture.toString();
        final String t5 = Files.createFile(directory.resolve("t5.safetensors")).toString();
        final var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", png);
        final var request = new ImageRequest("A tall ship", null, List.of(Base64.getEncoder().encodeToString(png.toByteArray())), true);
        final var transformer = new ModelEntry("Image", path, -1, ModelPurpose.FLUX_1);
        transformer.setFluxParams(new FluxParams(64, 64, 4, 12.5f, 3.5f, null));
        final var pup = new ModelEntry("PUP", path, 2, ModelPurpose.FLUX_PUP);
        final var lora = new ModelEntry("Adapter", path, 0, ModelPurpose.FLUX_LORA);
        ReflectionTestUtils.setField(lora, "adapterWeight", 0.5f);
        final var profile = new ChatParams();
        when(catalog.requireImageModels()).thenReturn(new ModelCatalogService.ImageModels(
                new ModelEntry("T5", t5, 12, ModelPurpose.FLUX_T5), transformer,
                new ModelEntry("VAE", path, 0, ModelPurpose.FLUX_1_VAE), 512,
                new ModelEntry("CLIP", path, 0, ModelPurpose.FLUX_CLIP), new ModelCatalogService.PromptModel(pup, profile), lora));
        when(bridge.loadPromptUpsampler(path, 2)).thenReturn(9L);
        when(bridge.generateChat(eq(9L), eq(profile), any(), isNull())).thenAnswer(call -> {
            final List<ChatMessage> messages = call.getArgument(2);
            assertEquals(List.of("A tall ship"), messages.stream().map(ChatMessage::getContent).toList());
            return "A tall ship at sunset";
        });
        final String caption = "A tall ship at sunset";
        when(bridge.generateImage(any(), any(), any(), eq(caption.getBytes(StandardCharsets.UTF_8)),
                eq(64), eq(64), eq(4), eq(12.5f), eq(512), eq(12), eq(-1), anyInt(), eq(1), eq(3.5f),
                eq(path.getBytes(StandardCharsets.UTF_8)), eq(0.5f), any(), eq(ClipTokenizer.encode(caption)),
                argThat(images -> images.length == 1 && images[0].length == 64 * 64 + 2),
                argThat(tokenizer -> tokenizer.length > 0), eq(32768), eq(true), eq(0.75f),
                any(), any())).thenReturn(new int[64 * 64]);
        final var generated = service.generateImage(request, ignored -> { });
        assertEquals(caption, generated.prompt());
        assertTrue(generated.imagePng().startsWith("iVBOR"));
        verify(bridge).freeModel(9L);
        service.shutdown();
    }

    /**
     * Expansion must keep references attached to the same inputs in both prompts.
     * @throws IOException if the PNG fixtures cannot be written
     */
    @Test
    void preservesReferenceMentionsDuringExpansion() throws IOException {
        final String path = fixture.toString();
        final var transformer = new ModelEntry("Klein", path, -1, ModelPurpose.FLUX_2_KLEIN_BASE);
        transformer.setFluxParams(new FluxParams(64, 64, 5, 6.5f, 4, 7));
        final var profile = new ChatParams();
        final var pup = new ModelEntry("PUP", path, 2, ModelPurpose.FLUX_PUP);
        when(catalog.requireImageModels()).thenReturn(new ModelCatalogService.ImageModels(
                new ModelEntry("Qwen", path, -1, ModelPurpose.FLUX_QWEN), transformer,
                new ModelEntry("VAE", path, 0, ModelPurpose.FLUX_VAE), 512, null,
                new ModelCatalogService.PromptModel(pup, profile), null));
        final var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "png", png);
        final String first = Base64.getEncoder().encodeToString(png.toByteArray());
        png.reset();
        ImageIO.write(new BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB), "png", png);
        final String second = Base64.getEncoder().encodeToString(png.toByteArray());
        final var request = new ImageRequest("Boat from @image2 on @image1", "fog from @image1", List.of(first, second), false);
        when(bridge.loadPromptUpsampler(path, 2)).thenReturn(9L);
        when(bridge.generateChat(eq(9L), eq(profile), any(), isNull())).thenAnswer(call -> {
            final List<ChatMessage> messages = call.getArgument(2);
            assertTrue(messages.get(0).getContent().contains("@imageN"));
            assertEquals(request.prompt(), messages.get(1).getContent());
            return "Red boat from @image2 on @image1";
        }).thenReturn("Red boat from @image1 on @image2", "A boat");
        final var captions = new java.util.ArrayList<String>();
        when(bridge.generateImage(any(), any(), any(), any(),
                eq(64), eq(64), eq(5), eq(6.5f), eq(512), eq(-1), eq(-1), eq(7), eq(2), eq(4f),
                any(), eq(1f), any(), any(), argThat(images -> images[0][0] == 32 && images[1][0] == 64),
                any(), eq(32768), eq(false), eq(0.75f), eq("fog from image 1".getBytes(StandardCharsets.UTF_8)),
                any())).thenAnswer(call -> {
                    captions.add(new String(call.getArgument(3, byte[].class), StandardCharsets.UTF_8));
                    return new int[64 * 64];
                });
        for (int i = 0; i < 3; i++) {
            assertTrue(service.generateImage(request, ignored -> { }).imagePng().startsWith("iVBOR"));
        }
        assertEquals(List.of("Red boat from image 2 on image 1", "Boat from image 2 on image 1",
                "Boat from image 2 on image 1"), captions);
        service.shutdown();
    }

    /** Verifies that both guidance inputs and the graph budget cross the JNI boundary. */
    @Test
    void forwardsKleinBaseConditioning() {
        final var model = new ModelEntry("Base", fixture.toString(), -1, ModelPurpose.FLUX_3_KLEIN_BASE);
        model.setFluxParams(new FluxParams(64, 64, 5, 16, 4, 7, 65536, 0.6f));
        when(catalog.requireImageModels()).thenReturn(new ModelCatalogService.ImageModels(
                new ModelEntry("Qwen", fixture.toString(), -1, ModelPurpose.FLUX_ENCODER), model,
                new ModelEntry("VAE", fixture.toString(), 0, ModelPurpose.FLUX_VAE), 512, null, null, null));
        when(bridge.generateImage(any(), any(), any(), eq("Sky".getBytes(StandardCharsets.UTF_8)),
                eq(64), eq(64), eq(5), eq(16f), eq(512), eq(-1), eq(-1), eq(7), eq(3), eq(4f),
                any(), eq(1f), any(), any(), any(), any(), eq(65536), eq(false), eq(0.6f),
                eq("clouds".getBytes(StandardCharsets.UTF_8)), any())).thenAnswer(call -> {
                    final var callback = call.getArgument(24, java.util.function.IntConsumer.class);
                    callback.accept(0);
                    callback.accept(1);
                    callback.accept(5);
                    return new int[64 * 64];
                });
        final var updates = new java.util.ArrayList<ImageProgress>();
        assertTrue(service.generateImage(new ImageRequest("Sky", "clouds", null, false), updates::add).imagePng().startsWith("iVBOR"));
        assertEquals(List.of(new ImageProgress(ImageProgress.Stage.PREPARING),
                new ImageProgress(ImageProgress.Stage.ENCODING), new ImageProgress(ImageProgress.Stage.DENOISING, 0, 5),
                new ImageProgress(ImageProgress.Stage.DENOISING, 1, 5), new ImageProgress(ImageProgress.Stage.DECODING, 5, 5)),
                updates);
        model.configure("Distilled", fixture.toString(), -1, ModelPurpose.FLUX);
        assertThrows(IllegalArgumentException.class, () -> service.generateImage(new ImageRequest("Sky", "clouds", null, false), updates::add));
        service.shutdown();
    }

    /**
     * Evicts the resident model and encodes RGB pixels without changing the selected model.
     * @throws Exception if the returned PNG cannot be decoded
     */
    @Test
    void generatesImageWithoutChangingChatSelection() throws Exception {
        final var chat = model(10L, ModelPurpose.CHAT);
        when(catalog.requireModel(10L)).thenReturn(chat);
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(10L);
        service.selectModel(10L);
        final var transformer = new ModelEntry("Image", fixture.toString(), -1, ModelPurpose.FLUX);
        transformer.setFluxParams(new FluxParams(64, 64, 4, 12.5f, 1.25f, 42));
        when(catalog.requireImageModels()).thenReturn(new ModelCatalogService.ImageModels(
                new ModelEntry("Encoder", fixture.toString(), 12, ModelPurpose.FLUX_ENCODER), transformer,
                new ModelEntry("Decoder", fixture.toString(), 0, ModelPurpose.FLUX_VAE), 320,
                null, null, null));
        final int[] pixels = new int[64 * 64];
        pixels[0] = 0x987654;
        when(bridge.generateImage(any(), any(), any(), eq("🌲".getBytes(StandardCharsets.UTF_8)),
                eq(64), eq(64), eq(4), eq(12.5f), eq(320), eq(12), eq(-1), eq(42),
                eq(3), eq(1.25f), any(), eq(1f), any(), any(), any(), any(), eq(32768), eq(false), eq(0.75f), any(), any())).thenReturn(pixels);
        final var png = Base64.getDecoder().decode(service.generateImage(new ImageRequest("🌲", null, List.of(), false), ignored -> { }).imagePng());
        final var image = ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(64, image.getWidth());
        assertEquals(0xff987654, image.getRGB(0, 0));
        assertEquals(10L, service.getSelectedModelId());
        final var order = inOrder(bridge);
        order.verify(bridge).freeModel(10L);
        order.verify(bridge).generateImage(any(), any(), any(), any(), eq(64), eq(64), eq(4), eq(12.5f),
                eq(320), eq(12), eq(-1), eq(42),
                eq(3), eq(1.25f), any(), eq(1f), any(), any(), any(), any(), eq(32768), eq(false), eq(0.75f), any(), any());
        service.shutdown();
    }

    /** Rejects missing image files before allocating or releasing any weights. */
    @Test
    void rejectsMissingImageWeights() {
        when(catalog.requireImageModels()).thenReturn(new ModelCatalogService.ImageModels(
                new ModelEntry("Encoder", fixture.toString(), -1, ModelPurpose.FLUX_ENCODER),
                new ModelEntry("Image", fixture.toString(), -1, ModelPurpose.FLUX),
                new ModelEntry("Decoder", "missing.safetensors", -1, ModelPurpose.FLUX_VAE), 320,
                null, null, null));
        assertTrue(assertThrows(IllegalStateException.class, () -> service.generateImage(new ImageRequest("sky", null, List.of(), false), ignored -> { }))
                .getMessage().contains("Decoder"));
        assertThrows(IllegalArgumentException.class, () -> new FluxParams(513, 512, 16, 16, 1, null));
        verifyNoInteractions(bridge);
    }

    /** Completes on the preferred chat model even when speech left Parler in memory. */
    @Test
    void restoresSelectedChatModelBeforeCompleting() {
        final ModelEntry firstChat = model(10L, ModelPurpose.CHAT);
        final ModelEntry selectedChat = model(20L, ModelPurpose.CHAT);
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        when(catalog.requireModel(20L)).thenReturn(selectedChat);
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(catalog.list()).thenReturn(List.of(firstChat, selectedChat, parler));
        when(bridge.loadModel(selectedChat.getPath(), 0)).thenReturn(20L);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);

        service.selectModel(selectedChat.getId());
        final TtsClipRequest speech = speechPrompt(parler.getId());
        speech.getChatParams().setContextSize(2048);
        speech.getChatParams().setMaxTokens(0);
        service.generateTts(speech);
        verify(bridge).generateSpeech(90L, speech.getChatParams(), speech.getMessages(), null, FULL_CLIP);

        final ChatRequest request = prompt(parler.getId());
        final ChatParams settings = request.getChatParams();
        when(bridge.generateChatWithPreview(eq(20L), eq(settings), eq(request.getMessages()), any())).thenReturn("Chat response");

        assertEquals("Chat response", service.generate(request, ignored -> { }));
        final var order = inOrder(bridge);
        order.verify(bridge).loadModel(parler.getPath(), 0);
        order.verify(bridge).freeModel(90L);
        order.verify(bridge).loadModel(selectedChat.getPath(), 0);
        order.verify(bridge).generateChatWithPreview(eq(20L), eq(settings), eq(request.getMessages()), any());
    }

    /** @param outOfMemory whether summary context allocation fails */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void swapsChatAndSummaryModelsWithoutOverlappingWeights(final boolean outOfMemory) {
        final ModelEntry chat = model(10L, ModelPurpose.CHAT);
        final ModelEntry summary = model(20L, ModelPurpose.SUMMARY);
        when(catalog.requireModel(chat.getId())).thenReturn(chat);
        when(catalog.requireModel(summary.getId())).thenReturn(summary);
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(10L, 11L);
        when(bridge.loadModel(summary.getPath(), 0)).thenReturn(20L);
        final var prompt = prompt(summary.getId());
        final var request = new SummaryRequest(summary.getId(), chat.getId(), prompt.getChatParams(),
                prompt.getMessages());
        final var generation = when(bridge.generateChat(20L, request.chatParams(), request.messages(), null));
        if (outOfMemory) {
            generation.thenThrow(new NativeMemoryException("Could not allocate summary context"));
        } else {
            generation.thenReturn("Summary");
        }

        final var order = inOrder(bridge);
        service.selectModel(chat.getId());
        order.verify(bridge).loadModel(chat.getPath(), 0);
        if (outOfMemory) {
            final var error = assertThrows(ModelMemoryException.class, () -> service.summarize(request));
            assertEquals(summary.getId(), error.getModelId());
        } else {
            assertEquals("Summary", service.summarize(request));
        }
        order.verify(bridge).freeModel(10L);
        order.verify(bridge).loadModel(summary.getPath(), 0);
        order.verify(bridge).generateChat(20L, request.chatParams(), request.messages(), null);
        order.verify(bridge).freeModel(20L);
        order.verify(bridge).loadModel(chat.getPath(), 0);
        service.generate(prompt(chat.getId()), ignored -> { });
        verify(bridge, times(2)).loadModel(chat.getPath(), 0);
        order.verify(bridge).generateChatWithPreview(eq(11L), any(), any(), any());
    }

    /** Reuses the tokenizer without reloading inference weights. */
    @Test
    void keepsTheModelLoadedAcrossCompletionsAndTokenCounting() {
        final ModelEntry chat = model(20L, ModelPurpose.CHAT);
        final ChatRequest request = prompt(chat.getId());
        when(catalog.requireModel(chat.getId())).thenReturn(chat);
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(20L);
        when(bridge.loadTokenizer(chat.getPath())).thenReturn(21L);
        when(bridge.countChatTokens(21L, request.getMessages())).thenReturn(6);

        service.generate(request, ignored -> { });
        assertEquals(6, service.getTokenCount(request));
        assertEquals(6, service.getTokenCount(request));
        service.generate(request, ignored -> { });
        service.shutdown();

        verify(bridge).loadModel(chat.getPath(), 0);
        verify(bridge).loadTokenizer(chat.getPath());
        verify(bridge).freeModel(21L);
        verify(bridge, times(2)).generateChatWithPreview(
                eq(20L), eq(request.getChatParams()), eq(request.getMessages()), any());
    }

    /** Returns a chat token count while Parler is still using the inference model. */
    @Test
    void countsChatTokensDuringSpeech() throws Exception {
        final ModelEntry chat = model(20L, ModelPurpose.CHAT);
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        final TtsClipRequest speech = speechPrompt(parler.getId());
        final ChatRequest request = prompt(chat.getId());
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finish = new CountDownLatch(1);
        when(catalog.requireModel(parler.getId())).thenReturn(parler);
        when(catalog.requireModel(chat.getId())).thenReturn(chat);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);
        when(bridge.loadTokenizer(chat.getPath())).thenReturn(21L);
        when(bridge.countChatTokens(21L, request.getMessages())).thenReturn(6);
        when(bridge.generateSpeech(90L, speech.getChatParams(), speech.getMessages(), null, FULL_CLIP)).thenAnswer(invocation -> {
            started.countDown();
            finish.await();
            return "speech";
        });
        final var executor = Executors.newFixedThreadPool(2);
        try {
            final var audio = executor.submit(() -> service.generateTts(speech));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            final var count = executor.submit(() -> service.getTokenCount(request));
            assertEquals(6, count.get(5, TimeUnit.SECONDS));
            finish.countDown();
            assertEquals("speech", audio.get(5, TimeUnit.SECONDS));
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }

    /** Two contexts share one Parler load, and a model switch waits for both contexts. */
    @Test
    void pinsOneModelAcrossConcurrentClips() throws Exception {
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        final ModelEntry chat = model(20L, ModelPurpose.CHAT);
        final TtsClipRequest speech = speechPrompt(parler.getId());
        final CountDownLatch started = new CountDownLatch(2);
        final CountDownLatch finish = new CountDownLatch(1);
        when(catalog.requireModel(parler.getId())).thenReturn(parler);
        when(catalog.requireModel(chat.getId())).thenReturn(chat);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(20L);
        when(bridge.generateSpeech(90L, speech.getChatParams(), speech.getMessages(), null, FULL_CLIP)).thenAnswer(invocation -> {
            started.countDown();
            finish.await();
            return "clip";
        });
        final var executor = Executors.newFixedThreadPool(3);
        try {
            final var first = executor.submit(() -> service.generateTts(speech));
            final var second = executor.submit(() -> service.generateTts(speech));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            final var select = executor.submit(() -> service.selectModel(chat.getId()));
            assertThrows(TimeoutException.class, () -> select.get(100, TimeUnit.MILLISECONDS));
            verify(bridge, never()).freeModel(90L);
            finish.countDown();
            assertEquals("clip", first.get(5, TimeUnit.SECONDS));
            assertEquals("clip", second.get(5, TimeUnit.SECONDS));
            select.get(5, TimeUnit.SECONDS);
            verify(bridge).loadModel(parler.getPath(), 0);
            verify(bridge).freeModel(90L);
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * @param gpuLayers GPU offload setting for the model
     * @throws Exception if either clip fails to finish
     */
    @ParameterizedTest
    @ValueSource(ints = {0, -1, 12})
    void rejectsConcurrentSpeechWhenOneContextIsRequested(final int gpuLayers) throws Exception {
        final ModelEntry parler = model(90L, ModelPurpose.TTS, gpuLayers);
        final TtsClipRequest speech = speechPrompt(parler.getId());
        speech.setTtsParams(new TtsParams(1, false, null, null, 1.0f, null));
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finish = new CountDownLatch(1);
        when(catalog.requireModel(parler.getId())).thenReturn(parler);
        when(bridge.loadModel(parler.getPath(), gpuLayers)).thenReturn(90L);
        when(bridge.generateSpeech(90L, speech.getChatParams(), speech.getMessages(), null, FULL_CLIP))
                .thenAnswer(invocation -> {
                    started.countDown();
                    finish.await();
                    return "first";
                }).thenReturn("second");
        final var executor = Executors.newFixedThreadPool(2);
        try {
            final var first = executor.submit(() -> service.generateTts(speech));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertThrows(SpeechCapacityException.class, () -> service.generateTts(speech));
            finish.countDown();
            assertEquals("first", first.get(5, TimeUnit.SECONDS));
            assertEquals("second", service.generateTts(speech));
            verify(bridge).loadModel(parler.getPath(), gpuLayers);
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * @param gpuLayers GPU offload setting for the model
     * @throws Exception if all requested CPU or GPU contexts cannot run concurrently
     */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void allowsMoreThanFourSpeechContextsAndReportsAllocationPressure(final int gpuLayers) throws Exception {
        final int count = 6;
        final var workers = new ChatTurnWorkers(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final var turns = workers.chatTurnService();
        final UUID turnId = UUID.randomUUID();
        final ModelEntry parler = model(90L, ModelPurpose.TTS, gpuLayers);
        final TtsClipRequest speech = speechPrompt(parler.getId());
        speech.setTtsParams(new TtsParams(count, false, null, null, 1.0f, null));
        final CountDownLatch started = new CountDownLatch(count);
        final CountDownLatch finish = new CountDownLatch(1);
        when(catalog.requireModel(parler.getId())).thenReturn(parler);
        when(bridge.loadModel(parler.getPath(), gpuLayers)).thenReturn(90L);
        when(bridge.generateSpeech(90L, speech.getChatParams(), speech.getMessages(), null, FULL_CLIP))
                .thenAnswer(invocation -> {
                    started.countDown();
                    finish.await();
                    throw new NativeMemoryException("allocation failed");
                });
        final var clients = Executors.newFixedThreadPool(count);
        try {
            final var jobs = IntStream.range(0, count)
                    .mapToObj(index -> clients.submit(() ->
                            assertThrows(ModelMemoryException.class, () ->
                                    turns.runSpeech(turnId, index, count, () -> service.generateTts(speech)))))
                    .toList();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            finish.countDown();
            for (final var job : jobs) {
                assertEquals(count, job.get(5, TimeUnit.SECONDS).getConcurrentSpeechContexts());
            }
        } finally {
            finish.countDown();
            workers.shutdown();
            clients.shutdownNow();
            service.shutdown();
        }
    }

    /** @param loadOrder expected order and overlap of the feature weights */
    @ParameterizedTest
    @EnumSource(FeatureLoadOrder.class)
    void loadsAndReleasesFeatureWeightsByStage(final FeatureLoadOrder loadOrder) {
        final ModelEntry bert = model(20L, ModelPurpose.BERT_ENCODER);
        final ModelEntry t5 = model(40L, ModelPurpose.T5_ENCODER);
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        final boolean concurrent = loadOrder == FeatureLoadOrder.CONCURRENT;
        final boolean sequential = loadOrder == FeatureLoadOrder.SEQUENTIAL;
        final CountDownLatch encodersLoading = new CountDownLatch(concurrent ? 3 : 2);
        for (final ModelEntry model : List.of(bert, t5, parler)) {
            when(catalog.requireModel(model.getId())).thenReturn(model);
            when(bridge.loadModel(model.getPath(), 0)).thenAnswer(invocation -> {
                if (!sequential && (model != parler || concurrent)) {
                    encodersLoading.countDown();
                    assertTrue(encodersLoading.await(5, TimeUnit.SECONDS), "Feature loads should overlap");
                }
                return model.getId();
            });
        }
        final SpeechModels encoders = sequential ? null
                : new SpeechModels(bert.getId(), t5.getId(), concurrent ? parler.getId() : null);
        final ChatRequest bertRequest = prompt(bert.getId());
        final ChatRequest t5Request = prompt(t5.getId());
        final TtsClipRequest speechRequest = speechPrompt(parler.getId());
        bertRequest.setSpeechModels(encoders);
        t5Request.setSpeechModels(encoders);
        speechRequest.setSpeechModels(concurrent ? encoders : null);

        try {
            service.encode(bertRequest);
            service.encode(t5Request);
            service.generateTts(speechRequest);

            final var order = inOrder(bridge);
            order.verify(bridge).encodeChat(bert.getId(), bertRequest.getChatParams(), bertRequest.getMessages(), false);
            if (sequential) {
                order.verify(bridge).freeModel(bert.getId());
                order.verify(bridge).loadModel(t5.getPath(), 0);
            }
            order.verify(bridge).encodeChat(t5.getId(), t5Request.getChatParams(), t5Request.getMessages(), false);
            if (!concurrent) {
                if (!sequential) {
                    order.verify(bridge).freeModel(bert.getId());
                }
                order.verify(bridge).freeModel(t5.getId());
                order.verify(bridge).loadModel(parler.getPath(), 0);
            } else {
                verify(bridge, never()).freeModel(bert.getId());
                verify(bridge, never()).freeModel(t5.getId());
            }
            order.verify(bridge).generateSpeech(parler.getId(), speechRequest.getChatParams(),
                    speechRequest.getMessages(), null, FULL_CLIP);
            for (final ModelEntry model : List.of(bert, t5, parler)) {
                verify(bridge).loadModel(model.getPath(), 0);
            }
        } finally {
            service.shutdown();
        }
    }

    /** A failed preload only affects the stage that needs that model. */
    @Test
    void keepsSuccessfulCompanionsWhenOneLoadFails() {
        final ModelEntry bert = model(20L, ModelPurpose.BERT_ENCODER);
        final ModelEntry t5 = model(40L, ModelPurpose.T5_ENCODER);
        when(catalog.requireModel(bert.getId())).thenReturn(bert);
        when(catalog.requireModel(t5.getId())).thenReturn(t5);
        when(bridge.loadModel(bert.getPath(), 0)).thenReturn(bert.getId());
        when(bridge.loadModel(t5.getPath(), 0)).thenThrow(new IllegalStateException("Cannot load T5"));
        final SpeechModels models = new SpeechModels(bert.getId(), t5.getId(), null);
        final ChatRequest bertRequest = prompt(bert.getId());
        final ChatRequest t5Request = prompt(t5.getId());
        bertRequest.setSpeechModels(models);
        t5Request.setSpeechModels(models);

        try {
            service.encode(bertRequest);
            assertThrows(IllegalStateException.class, () -> service.encode(t5Request));
            verify(bridge).loadModel(t5.getPath(), 0);
        } finally {
            service.shutdown();
        }
        verify(bridge).freeModel(bert.getId());
    }

    /** A failed native preload identifies the encoder and suggests changing the load order. */
    @Test
    void reportsConcurrentWeightAllocationFailure() {
        final ModelEntry bert = model(20L, ModelPurpose.BERT_ENCODER);
        final ModelEntry t5 = model(40L, ModelPurpose.T5_ENCODER);
        when(catalog.requireModel(bert.getId())).thenReturn(bert);
        when(catalog.requireModel(t5.getId())).thenReturn(t5);
        when(bridge.loadModel(bert.getPath(), 0)).thenReturn(bert.getId());
        when(bridge.loadModel(t5.getPath(), 0)).thenThrow(new NativeMemoryException("Out of memory"));
        final ChatRequest bertRequest = prompt(bert.getId());
        final ChatRequest t5Request = prompt(t5.getId());
        final SpeechModels models = new SpeechModels(bert.getId(), t5.getId(), null);
        bertRequest.setSpeechModels(models);
        t5Request.setSpeechModels(models);

        try {
            service.encode(bertRequest);
            final ModelMemoryException error = assertThrows(ModelMemoryException.class,
                    () -> service.encode(t5Request));
            assertEquals(t5.getId(), error.getModelId());
            assertEquals(t5.getLabel(), error.getModelLabel());
            assertEquals(ModelMemoryException.Stage.WEIGHTS, error.getStage());
            assertTrue(error.getMessage().contains("Context size only affects inference after the weights load"));
            assertTrue(error.getMessage().contains("load order that keeps fewer models in memory"));
        } finally {
            service.shutdown();
        }
    }

    /** Inference allocation failures identify the model with the context and suggest a smaller one. */
    @Test
    void reportsSpeechContextAllocationFailure() {
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        final TtsClipRequest request = speechPrompt(parler.getId());
        when(catalog.requireModel(parler.getId())).thenReturn(parler);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(parler.getId());
        when(bridge.generateSpeech(parler.getId(), request.getChatParams(), request.getMessages(), null, FULL_CLIP))
                .thenThrow(new NativeMemoryException("Out of memory"));

        final ModelMemoryException error = assertThrows(ModelMemoryException.class, () -> service.generateTts(request));
        assertEquals(parler.getLabel(), error.getModelLabel());
        assertEquals(ModelMemoryException.Stage.CONTEXT, error.getStage());
        assertTrue(error.getMessage().contains("A smaller context or batch size may help"));
        service.shutdown();
        verify(bridge).freeModel(parler.getId());
    }

    /** Reports that a chat model is needed when the catalog contains only speech models. */
    @Test
    void requiresChatModelForCompletion() {
        final ModelEntry parler = model(90L, ModelPurpose.TTS);
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(catalog.list()).thenReturn(List.of(parler));

        final ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.generate(prompt(parler.getId()), ignored -> { }));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals("Add a chat model first", error.getReason());
        verifyNoInteractions(bridge);
    }

    /** @param purpose non-selectable companion or image registration */
    @ParameterizedTest
    @EnumSource(value = ModelPurpose.class, names = {"POCKET_TTS_PROJECTOR", "QWEN3_TTS_PROJECTOR", "FLUX_2_KLEIN", "FLUX_VAE"})
    void rejectsStandaloneImageAndProjectorSelection(final ModelPurpose purpose) {
        registeredModel(8L, purpose);
        assertThrows(IllegalArgumentException.class, () -> service.selectModel(8L));
        verifyNoInteractions(bridge);
    }

    /** @param concurrent whether GoEmotion stays resident with the speech pair */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void loadsSpeechPairTogetherAndKeepsClassifierOnlyForConcurrent(final boolean concurrent) {
        final var bert = registeredModel(20L, ModelPurpose.BERT_ENCODER);
        final var speech = registeredModel(95L, ModelPurpose.QWEN3_TTS);
        final var projector = model(96L, ModelPurpose.QWEN3_TTS_PROJECTOR, -1);
        when(catalog.requireSpeechProjector(FeatureSlot.QWEN3_TTS_PROJECTOR)).thenReturn(projector);
        final var loading = new CountDownLatch(concurrent ? 3 : 2);
        when(bridge.loadModel(bert.getPath(), 0)).thenAnswer(call -> {
            if (concurrent) {
                loading.countDown();
                assertTrue(loading.await(5, TimeUnit.SECONDS));
            }
            return 20L;
        });
        when(bridge.loadModel(speech.getPath(), 0)).thenAnswer(call -> {
            loading.countDown();
            assertTrue(loading.await(5, TimeUnit.SECONDS));
            return 95L;
        });
        when(bridge.loadProjector(projector.getPath(), SpeechOptions.Representation.RESIDUAL, true)).thenAnswer(call -> {
            loading.countDown();
            assertTrue(loading.await(5, TimeUnit.SECONDS));
            return 96L;
        });
        final var companions = concurrent ? new SpeechModels(20L, null, 95L) : null;
        final var classification = prompt(20L);
        classification.setSpeechModels(companions);
        final var clip = speechPrompt(95L);
        clip.setSpeechModels(companions);
        try {
            service.encode(classification);
            assertEquals(concurrent ? 0 : 2, loading.getCount());
            service.generateTts(clip);
            if (concurrent) {
                verify(bridge, never()).freeModel(20L);
            } else {
                final var order = inOrder(bridge);
                order.verify(bridge).freeModel(20L);
                order.verify(bridge).loadModel(speech.getPath(), 0);
                final var moduleOrder = inOrder(bridge);
                moduleOrder.verify(bridge).freeModel(20L);
                moduleOrder.verify(bridge).loadProjector(projector.getPath(), SpeechOptions.Representation.RESIDUAL, true);
            }
            verify(bridge).loadModel(speech.getPath(), 0);
            verify(bridge).loadProjector(projector.getPath(), SpeechOptions.Representation.RESIDUAL, true);
        } finally {
            service.shutdown();
        }
        verify(bridge).freeProjector(96L);
        verify(bridge).freeModel(95L);
        verify(bridge).freeModel(20L);
    }

    /** A missing module fails before the decoder is allocated. */
    @Test
    void requiresProjectorBeforeLoadingSpeechWeights() {
        registeredModel(95L, ModelPurpose.POCKET_TTS);
        when(catalog.requireSpeechProjector(FeatureSlot.POCKET_TTS_PROJECTOR))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThrows(ResponseStatusException.class, () -> service.generateTts(speechPrompt(95L)));
        verifyNoInteractions(bridge);
    }

    /** @param purpose projected speech role under test */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ModelPurpose.class, names = {"POCKET_TTS", "QWEN3_TTS"})
    void routesProjectedClipsAndStreamsAtTheNativeSampleRate(final ModelPurpose purpose) {
        final var model = registeredModel(95L, purpose);
        final var type = purpose == ModelPurpose.POCKET_TTS ? SpeechOptions.Representation.CONTINUOUS
                : SpeechOptions.Representation.RESIDUAL;
        final byte[] sample = {1, 0, 3};
        final FeatureSlot slot = SpeechEngine.forModel(model).projector;
        final var projector = model(96L, slot.purpose, -1);
        when(catalog.requireSpeechProjector(slot)).thenReturn(projector);
        when(bridge.loadProjector(projector.getPath(), type, true)).thenReturn(96L);
        final var recording = mock(VoiceSample.class);
        when(recording.audio()).thenReturn(sample);
        when(catalog.voiceSample(95L)).thenReturn(recording);
        final var request = speechPrompt(95L);
        request.setSpeechModels(new SpeechModels(null, 40L, 95L));
        when(bridge.loadModel(model.getPath(), 0)).thenReturn(95L);
        when(bridge.generateSpeech(eq(95L), eq(request.getChatParams()), any(), isNull(),
                eq(new SpeechOptions.Projected(type, 96L, sample))))
                .thenReturn("AQI=", "AwQ=");
        final var workers = new ChatTurnWorkers(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        try {
            assertEquals("AQI=", service.generateTts(request));
            final var stream = new TtsStreamRequest(95L, request.getChatParams(), request.getSpeechModels(),
                    List.of(new TtsStreamClip("Next!", null)), null, null);
            final String encoded = service.generateTtsStream(stream, UUID.randomUUID(), workers.chatTurnService());
            final byte[] wav = Base64.getDecoder().decode(encoded);
            final ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(24_000, header.getInt(24));
            assertEquals(48_000, header.getInt(28));
            assertArrayEquals(new byte[] {3, 4}, Arrays.copyOfRange(wav, 44, wav.length));
            verify(catalog, never()).requireModel(40L);
            verify(bridge).loadProjector(projector.getPath(), type, true);
            verify(bridge, never()).loadModel(projector.getPath(), -1);
            request.setEmbeddings(new float[][] {{1}});
            assertThrows(IllegalArgumentException.class, () -> service.generateTts(request));
        } finally {
            workers.shutdown();
            service.shutdown();
        }
        verify(bridge).freeProjector(96L);
        verify(bridge, never()).freeModel(96L);
    }

    /** @param purpose projected speech engine */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ModelPurpose.class, names = {"POCKET_TTS", "QWEN3_TTS"})
    void sizesProjectedSpeechAfterSharedWeightsAreResident(final ModelPurpose purpose) {
        final var model = model(96L, purpose, -1);
        final var tts = new TtsParams(8, false, null, null, 1, 6144);
        model.setTtsParams(tts);
        final var params = new ChatParams();
        final var plan = SpeechEngine.forModel(model).memoryPlan(model.getTtsParams(), params, false);
        when(bridge.estimateSpeechConcurrency(96L, params, 6144, 8, 0, -1)).thenReturn(3);
        assertEquals(3, plan.capacity(bridge, 96L, params, 8));
    }

    /** Streaming reuses conditioning and assembles a playable WAV in sentence order. */
    @Test
    void assemblesStreamClipsInOrderAndReusesVoiceEmbeddings() {
        final ModelEntry parler = model(90L, ModelPurpose.TTS, -1);
        final var settings = new ChatParams();
        final float[][] voice = {{0.5f}};
        final var request = new TtsStreamRequest(90L, settings, null,
                List.of(new TtsStreamClip("First.", 0), new TtsStreamClip("Second.", null)),
                Collections.singletonList(voice), new TtsParams(2, true, null, null, 1.0f, 4000));
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(bridge.loadModel(parler.getPath(), -1)).thenReturn(90L);
        when(bridge.estimateSpeechConcurrency(90L, settings, 4000, 2, 10, -1)).thenReturn(1);
        when(bridge.generateSpeech(eq(90L), eq(settings), any(), eq(voice), eq(new SpeechOptions.Codebooks(10, -1, 1.0f))))
                .thenAnswer(call -> {
                    final List<ChatMessage> messages = call.getArgument(2);
                    assertEquals("First.", messages.get(0).getContent());
                    return "AQI=";
                });
        when(bridge.generateSpeech(eq(90L), eq(settings), any(), isNull(), eq(new SpeechOptions.Codebooks(10, -1, 1.0f))))
                .thenAnswer(call -> {
                    final List<ChatMessage> messages = call.getArgument(2);
                    assertEquals("Second.", messages.get(0).getContent());
                    return "AwQ=";
                });
        final var workers = new ChatTurnWorkers(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 2));
        final var turns = workers.chatTurnService();
        try {
            final UUID turn = UUID.randomUUID();
            final String encoded = service.generateTtsStream(request, turn, turns);
            assertEquals(encoded, service.generateTtsStream(request, turn, turns));
            final byte[] wav = Base64.getDecoder().decode(encoded);
            final ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals("RIFF", new String(wav, 0, 4, StandardCharsets.US_ASCII));
            assertEquals(44_100, header.getInt(24));
            assertEquals(4, header.getInt(40));
            assertArrayEquals(new byte[] {1, 2, 3, 4}, Arrays.copyOfRange(wav, 44, wav.length));
            verify(bridge).loadModel(parler.getPath(), -1);
            verify(bridge).generateSpeech(eq(90L), eq(settings), any(), eq(voice), eq(new SpeechOptions.Codebooks(10, -1, 1.0f)));
        } finally {
            workers.shutdown();
            service.shutdown();
        }
    }

    /**
     * @param serverLimit deployment-wide context limit
     * @param admitted contexts that can enter native inference concurrently
     * @throws Exception if a worker cannot complete
     */
    @ParameterizedTest
    @CsvSource({"0, 10", "3, 3"})
    void admitsSpeechAccordingToGpuMemoryAndTheOptionalServerLimit(final int serverLimit, final int admitted)
            throws Exception {
        service.setMaxSpeechContexts(serverLimit);
        assertEquals(serverLimit, service.getMaxSpeechContexts());
        final var model = model(90L, ModelPurpose.TTS, -1);
        final var request = speechPrompt(90L);
        final var params = request.getChatParams();
        request.setTtsParams(new TtsParams(12, false, null, null, 1.0f, 7885));
        final int estimateLimit = serverLimit == 0 ? 12 : serverLimit;
        final var started = new CountDownLatch(admitted);
        final var finish = new CountDownLatch(1);
        final var callers = Executors.newFixedThreadPool(admitted);
        when(catalog.requireModel(90L)).thenReturn(model);
        when(bridge.loadModel(model.getPath(), -1)).thenReturn(90L);
        when(bridge.estimateSpeechConcurrency(90L, params, 7885, estimateLimit, 0, -1)).thenReturn(admitted);
        when(bridge.generateSpeech(90L, params, request.getMessages(), null, FULL_CLIP)).thenAnswer(call -> {
            started.countDown();
            assertTrue(finish.await(10, TimeUnit.SECONDS));
            return "AQI=";
        });
        try {
            final var active = IntStream.range(0, admitted)
                    .mapToObj(index -> callers.submit(() -> service.generateTts(request))).toList();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertThrows(SpeechCapacityException.class, () -> service.generateTts(request));
            finish.countDown();
            for (final var clip : active) {
                assertEquals("AQI=", clip.get(5, TimeUnit.SECONDS));
            }
            assertEquals("AQI=", service.generateTts(request));
        } finally {
            finish.countDown();
            callers.shutdownNow();
            service.shutdown();
        }
    }

    /** Negative server limits would prevent every request from being admitted. */
    @Test
    void rejectsANegativeDeploymentLimit() {
        assertThrows(IllegalArgumentException.class, () -> service.setMaxSpeechContexts(-1));
        assertEquals(0, service.getMaxSpeechContexts());
    }

    /** @return requests with malformed stream settings or missing conditioning */
    private static Stream<TtsStreamRequest> malformedStreams() {
        final var params = new ChatParams();
        final var clip = List.of(new TtsStreamClip("Hello", null));
        return Stream.of(
                new TtsStreamRequest(null, params, null, clip, null, null),
                new TtsStreamRequest(90L, null, null, clip, null, null),
                new TtsStreamRequest(90L, params, null, null, null, null),
                new TtsStreamRequest(90L, params, null, List.of(), null, null),
                new TtsStreamRequest(90L, params, null, Arrays.asList((TtsStreamClip) null), null, null),
                new TtsStreamRequest(90L, params, null, List.of(new TtsStreamClip(null, null)), null, null),
                new TtsStreamRequest(90L, params, null, List.of(new TtsStreamClip(" ", null)), null, null),
                new TtsStreamRequest(90L, params, null, List.of(new TtsStreamClip("Hello", -1)), null, null),
                new TtsStreamRequest(90L, params, null, List.of(new TtsStreamClip("Hello", 0)), null, null),
                new TtsStreamRequest(90L, params, null, List.of(new TtsStreamClip("Hello", 0)),
                        Collections.singletonList(null), null));
    }

    /** @param request invalid stream submitted by a client */
    @ParameterizedTest
    @MethodSource("malformedStreams")
    void rejectsInvalidSpeechPlansBeforeStartingNativeWork(final TtsStreamRequest request) {
        assertThrows(IllegalArgumentException.class, () -> service.generateTtsStream(request, null, null));
        verifyNoInteractions(bridge);
    }

    /** A standalone request may use default conditioning and explicit codec settings. */
    @Test
    void streamsWithExplicitCodecSettingsAndNoVoiceEmbedding() {
        final var parler = model(90L, ModelPurpose.TTS);
        final var params = new ChatParams();
        final var workers = new ChatTurnWorkers(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final var turns = workers.chatTurnService();
        when(catalog.requireModel(90L)).thenReturn(parler);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);
        when(bridge.generateSpeech(eq(90L), eq(params), any(), isNull(), eq(new SpeechOptions.Codebooks(32, 0, 1.25f)))).thenReturn("AQI=");
        try {
            final var request = new TtsStreamRequest(90L, params, null,
                    List.of(new TtsStreamClip("Hello.", null)), null, new TtsParams(2, true, 32, 0, 1.25f, null));
            assertEquals(46, Base64.getDecoder().decode(service.generateTtsStream(request, UUID.randomUUID(), turns)).length);
        } finally {
            workers.shutdown();
            service.shutdown();
        }
    }

    /** A failed weight allocation must never leave a null handle in the cache. */
    @Test
    void canRetryAfterWeightAdmissionFails() {
        final var entry = model(10L, ModelPurpose.CHAT);
        when(catalog.requireModel(10L)).thenReturn(entry);
        when(bridge.loadModel(entry.getPath(), 0)).thenReturn(0L, 123L);
        try {
            final var error = assertThrows(ModelMemoryException.class, () -> service.selectModel(10L));
            assertEquals(ModelMemoryException.Stage.WEIGHTS, error.getStage());
            service.selectModel(10L);
            assertEquals(10L, service.getSelectedModelId());
        } finally {
            service.shutdown();
        }
        verify(bridge).freeModel(123L);
        verify(bridge, never()).freeModel(0L);
    }

    /** Validates lifecycle transitions and the user-facing failure after shutdown. */
    @Test
    void initializesAndReleasesSelectedModels() {
        final var first = model(10L, ModelPurpose.CHAT);
        final var second = model(20L, ModelPurpose.CHAT);
        when(catalog.requireModel(10L)).thenReturn(first);
        when(catalog.requireModel(20L)).thenReturn(second);
        when(bridge.loadModel(first.getPath(), 0)).thenReturn(10L);
        when(bridge.loadModel(second.getPath(), 0)).thenReturn(20L);
        when(catalog.defaultModelId()).thenReturn(null, 20L);
        assertNull(service.getSelectedModelId());
        service.setLogLevel("WARN");
        service.initializeBackend();
        verify(bridge).setLogLevel(service.getLogLevel());
        verify(bridge).initBackend();
        service.selectModel(10L);
        assertEquals(10L, service.getSelectedModelId());
        service.deleteModel(20L);
        verify(bridge, never()).freeModel(10L);
        service.deleteModel(10L);
        assertEquals(20L, service.getSelectedModelId());
        verify(bridge).freeModel(10L);
        service.selectModel(20L);
        service.resetForRestore(10L);
        verify(bridge).freeModel(20L);
        assertEquals(10L, service.getSelectedModelId());
        service.shutdown();
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> service.getTokenCount(prompt(10L))).getStatusCode());
    }

    /** The selected model acts as the default for direct encoder and token count calls. */
    @Test
    void routesDefaultModelRequestsAndUpdatesTokenizersOnSelectionChanges() {
        final var bert = model(10L, ModelPurpose.BERT_ENCODER);
        final var t5 = model(20L, ModelPurpose.T5_ENCODER);
        final var request = prompt(null);
        when(catalog.defaultModelId()).thenReturn(null);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.encode(request)).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.getTokenCount(request)).getStatusCode());
        when(catalog.defaultModelId()).thenReturn(10L);
        when(catalog.requireModel(10L)).thenReturn(bert);
        when(catalog.requireModel(20L)).thenReturn(t5);
        when(bridge.loadModel(bert.getPath(), 0)).thenReturn(10L);
        when(bridge.loadTokenizer(bert.getPath())).thenReturn(11L);
        when(bridge.loadTokenizer(t5.getPath())).thenReturn(21L);
        when(bridge.countChatTokens(11L, request.getMessages())).thenReturn(5);
        when(bridge.countChatTokens(21L, request.getMessages())).thenReturn(7);
        when(bridge.encodeChat(10L, request.getChatParams(), request.getMessages(), true)).thenReturn("conditioned");
        when(bridge.classifyEmbeddings(any(float[][].class))).thenReturn("{\"joy\":80.0}");
        try {
            assertEquals(5, service.getTokenCount(request));
            request.setTruncateEncoderInput(true);
            assertEquals("conditioned", service.encode(request));
            assertEquals("{\"joy\":80.0}", service.classifyEmbeddings(new float[][] {{1}}));
            request.setModelEntryId(20L);
            assertEquals(7, service.getTokenCount(request));
            verify(bridge).freeModel(11L);
        } finally {
            service.shutdown();
        }
    }

    /** Preview requests keep their streaming callback when falling back to the first chat model. */
    @Test
    void forwardsThePreviewCallbackForDefaultChatRequests() {
        final var chat = model(10L, ModelPurpose.CHAT);
        final var request = prompt(null);
        final var preview = new java.io.ByteArrayOutputStream();
        final Consumer<byte[]> onPiece = preview::writeBytes;
        when(catalog.list()).thenReturn(List.of(chat));
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(10L);
        when(bridge.generateChatWithPreview(10L, request.getChatParams(), request.getMessages(), onPiece))
                .thenAnswer(call -> {
                    onPiece.accept("Hello".getBytes(StandardCharsets.UTF_8));
                    return "Hello world";
                });
        try {
            assertEquals("Hello world", service.generate(request, onPiece));
            assertEquals("Hello", preview.toString(StandardCharsets.UTF_8));
        } finally {
            service.shutdown();
        }
    }

    /** A sequential weight failure has model-specific guidance and can be retried. */
    @Test
    void reportsWeightFailureAndSkipsUnavailableSpeechCompanions() {
        final var bert = model(10L, ModelPurpose.BERT_ENCODER);
        final var wrongRole = model(20L, ModelPurpose.CHAT);
        final var request = prompt(10L);
        request.setSpeechModels(new SpeechModels(10L, 20L, 90L));
        when(catalog.requireModel(10L)).thenReturn(bert);
        when(catalog.requireModel(20L)).thenReturn(wrongRole);
        when(catalog.requireModel(90L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND),
                new ResponseStatusException(HttpStatus.NOT_FOUND),
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        when(bridge.loadModel(bert.getPath(), 0)).thenThrow(new NativeMemoryException("allocation failed"))
                .thenReturn(10L);
        when(bridge.encodeChat(10L, request.getChatParams(), request.getMessages(), false))
                .thenReturn("encoded");
        try {
            final ModelMemoryException failure = assertThrows(ModelMemoryException.class,
                    () -> service.encode(request));
            assertEquals(ModelMemoryException.Stage.WEIGHTS, failure.getStage());
            assertTrue(failure.getMessage().contains("try a smaller model or fewer GPU layers"));
            assertEquals("encoded", service.encode(request));
            verify(bridge, never()).loadModel(wrongRole.getPath(), 0);
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                    () -> service.encode(request)).getStatusCode());
        } finally {
            service.shutdown();
        }
    }

    /** An interrupted request cannot load or generate on the native backend. */
    @Test
    void rejectsInterruptedRequestsBeforeLoading() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> service.generateTts(speechPrompt(90L)));
            verifyNoInteractions(catalog, bridge);
        } finally {
            Thread.interrupted();
            service.shutdown();
        }
    }

    /**
     * @param gpuLayers model offload setting
     * @param contexts configured clip concurrency
     */
    @ParameterizedTest
    @CsvSource({"0, 3", "-1, 1"})
    void skipsGpuEstimatesWhenTheyCannotIncreaseParallelism(final int gpuLayers, final int contexts) {
        final var model = model(90L, ModelPurpose.TTS, gpuLayers);
        final var request = speechPrompt(90L);
        final var settings = request.getChatParams();
        request.setTtsParams(new TtsParams(contexts, false, null, null, 1.0f, 512));
        when(catalog.requireModel(90L)).thenReturn(model);
        when(bridge.loadModel(model.getPath(), gpuLayers)).thenReturn(90L);
        when(bridge.generateSpeech(90L, settings, request.getMessages(), null, FULL_CLIP)).thenReturn("audio");
        try {
            assertEquals("audio", service.generateTts(request));
            verify(bridge, never()).estimateSpeechConcurrency(90L, settings, 512, contexts, 0, -1);
        } finally {
            service.shutdown();
        }
    }

    /**
     * Speech with another set of weights must wait until the active contexts drain.
     *
     * @throws Exception if the active clip cannot finish
     */
    @Test
    void rejectsRequestsForAnotherSpeechGroupWhileContextsAreActive() throws Exception {
        final var other = registeredModel(91L, ModelPurpose.TTS);
        final var encoder = registeredModel(40L, ModelPurpose.T5_ENCODER);
        final var companion = speechPrompt(90L);
        companion.setSpeechModels(new SpeechModels(null, 40L, null));
        withActiveSpeech(() -> {
            assertThrows(SpeechCapacityException.class, () -> service.generateTts(companion));
            assertThrows(SpeechCapacityException.class, () -> service.generateTts(speechPrompt(91L)));
            verify(bridge, never()).loadModel(encoder.getPath(), 0);
            verify(bridge, never()).loadModel(other.getPath(), 0);
        });
    }

    /**
     * The same model cannot share an active context limit calculated under a different budget.
     *
     * @throws Exception if the active clip cannot finish
     */
    @Test
    void rejectsIncompatibleSpeechMemoryBudget() throws Exception {
        final var budgeted = speechPrompt(90L);
        budgeted.setTtsParams(new TtsParams(2, false, null, null, 1.0f, 512));
        withActiveSpeech(() -> assertThrows(SpeechCapacityException.class, () -> service.generateTts(budgeted)));
    }

    /**
     * Holds one of two available speech contexts while a second request arrives.
     *
     * @param checks assertions to make during synthesis
     * @throws Exception if the clip cannot start or finish
     */
    private void withActiveSpeech(final Runnable checks) throws Exception {
        final var started = new CountDownLatch(1);
        final var finish = new CountDownLatch(1);
        final var request = blockingClip(started, finish);
        final var executor = Executors.newSingleThreadExecutor();
        try {
            final var active = executor.submit(() -> service.generateTts(request));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            checks.run();
            finish.countDown();
            assertEquals("audio", active.get(5, TimeUnit.SECONDS));
        } finally {
            finish.countDown();
            executor.shutdownNow();
            service.shutdown();
        }
    }

    /**
     * Arranges a speech call with a controlled rendering interval.
     *
     * @param started signal that the context is in use
     * @param finish signal that synthesis can finish
     * @return request matched by the native bridge
     */
    private TtsClipRequest blockingClip(final CountDownLatch started, final CountDownLatch finish) {
        final var parler = registeredModel(90L, ModelPurpose.TTS);
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);
        final var request = speechPrompt(90L);
        when(bridge.generateSpeech(90L, request.getChatParams(), request.getMessages(), null, FULL_CLIP)).thenAnswer(call -> {
            started.countDown();
            assertTrue(finish.await(5, TimeUnit.SECONDS));
            return "audio";
        });
        return request;
    }

    /** @throws Exception if a stream fails to resume when its context becomes available */
    @Test
    void waitsForAnActiveClipBeforeStartingAStream() throws Exception {
        final var parler = model(90L, ModelPurpose.TTS);
        final var request = speechPrompt(90L);
        final var stream = new TtsStreamRequest(90L, new ChatParams(), null,
                List.of(new TtsStreamClip("Waiting.", null)), null, null);
        service.setMaxSpeechContexts(1);
        final var active = new CountDownLatch(1);
        final var waiting = new CountDownLatch(1);
        final var finish = new CountDownLatch(1);
        when(catalog.requireModel(90L)).thenReturn(parler).thenAnswer(call -> {
            waiting.countDown();
            return parler;
        });
        when(bridge.loadModel(parler.getPath(), 0)).thenReturn(90L);
        when(bridge.generateSpeech(90L, request.getChatParams(), request.getMessages(), null, FULL_CLIP)).thenAnswer(call -> {
            active.countDown();
            assertTrue(finish.await(5, TimeUnit.SECONDS));
            return "AQI=";
        });
        when(bridge.generateSpeech(eq(90L), eq(stream.chatParams()), any(), isNull(), eq(new SpeechOptions.Codebooks(10, -1, 1.0f))))
                .thenReturn("AwQ=");

        final var workers = new ChatTurnWorkers(
                new ChatTurnProperties(2, Duration.ofHours(1), Duration.ofMinutes(1), 1));
        final var turns = workers.chatTurnService();
        final var executor = Executors.newFixedThreadPool(2);
        try {
            final var clip = executor.submit(() -> service.generateTts(request));
            assertTrue(active.await(5, TimeUnit.SECONDS));
            final var response = executor.submit(() -> service.generateTtsStream(stream, UUID.randomUUID(), turns));
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> response.get(100, TimeUnit.MILLISECONDS));
            finish.countDown();
            assertEquals("AQI=", clip.get(5, TimeUnit.SECONDS));
            final byte[] wav = Base64.getDecoder().decode(response.get(5, TimeUnit.SECONDS));
            assertArrayEquals(new byte[] {3, 4}, Arrays.copyOfRange(wav, 44, wav.length));
            verify(bridge).loadModel(parler.getPath(), 0);
        } finally {
            finish.countDown();
            workers.shutdown();
            executor.shutdownNow();
            service.shutdown();
        }
    }

    /**
     * A queued chat takes priority over new speech and can be interrupted without changing models.
     *
     * @throws Exception if the active clip cannot finish
     */
    @Test
    void interruptsCompletionWhileItWaitsForActiveSpeech() throws Exception {
        withActiveSpeech(() -> {
            final var completion = new FutureTask<>(() -> service.generate(prompt(20L), ignored -> { }));
            final var chatWorker = new Thread(completion, "waiting-chat-completion");
            chatWorker.start();
            try {
                Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> chatWorker.getState() == Thread.State.WAITING);
                assertThrows(SpeechCapacityException.class, () -> service.generateTts(speechPrompt(90L)));
            } finally {
                chatWorker.interrupt();
            }
            assertInterruptedChat(completion);
        });
    }

    /**
     * Checks the HTTP error propagated by a canceled waiter.
     *
     * @param completion result of the interrupted worker
     */
    private void assertInterruptedChat(final FutureTask<String> completion) {
        final var error = assertThrows(ExecutionException.class, () -> completion.get(5, TimeUnit.SECONDS));
        final var failure = (ResponseStatusException) error.getCause();
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatusCode());
        assertTrue(failure.getCause() instanceof InterruptedException);
        verify(catalog, never()).requireModel(20L);
    }

    /**
     * Creates a model fixture with a catalog ID.
     *
     * @param id model ID
     * @param purpose role assigned to the model
     * @return model fixture
     */
    private ModelEntry model(final Long id, final ModelPurpose purpose) {
        return model(id, purpose, 0);
    }

    /**
     * Creates a model fixture with a catalog ID and GPU offload settings.
     *
     * @param id model ID
     * @param purpose role assigned to the model
     * @param gpuLayers number of GPU layers to offload
     * @return model fixture
     */
    private ModelEntry model(final Long id, final ModelPurpose purpose, final int gpuLayers) {
        final ModelEntry entry = new ModelEntry("Model " + id, "/models/" + id + ".gguf", gpuLayers, purpose);
        ReflectionTestUtils.setField(entry, "id", id);
        return entry;
    }

    /** @param modelId selected speech registration
     * @return clip request with shared generation defaults */
    private TtsClipRequest speechPrompt(final Long modelId) {
        final var request = new TtsClipRequest();
        request.setMessages(List.of(new ChatMessage(ChatMessageRole.USER, "Hello")));
        request.setModelEntryId(modelId);
        return request;
    }

    /**
     * Creates a prompt addressed to a particular model.
     *
     * @param modelId model to use
     * @return prompt with default settings
     */
    private ChatRequest prompt(final Long modelId) {
        final ChatRequest request = new ChatRequest();
        request.setMessages(List.of(new ChatMessage(ChatMessageRole.USER, "Hello")));
        request.setModelEntryId(modelId);
        return request;
    }

    /**
     * Registers a fixture for catalog lookups made by the backend.
     *
     * @param id registration ID
     * @param purpose feature served by the registration
     * @return registration with default CPU settings
     */
    private ModelEntry registeredModel(final Long id, final ModelPurpose purpose) {
        final var entry = model(id, purpose);
        when(catalog.requireModel(id)).thenReturn(entry);
        return entry;
    }

    /** A failed parallel load must not prevent a later attempt to load the encoder by itself. */
    @Test
    void retriesFailedCompanionAsStandaloneEncoder() {
        final var bert = registeredModel(20L, ModelPurpose.BERT_ENCODER);
        final var t5 = registeredModel(40L, ModelPurpose.T5_ENCODER);
        final var request = prompt(40L);
        request.setSpeechModels(new SpeechModels(20L, 40L, null));
        final var failure = new UnsatisfiedLinkError("Encoder unavailable");
        when(bridge.loadModel(bert.getPath(), 0)).thenReturn(20L);
        when(bridge.loadModel(t5.getPath(), 0)).thenThrow(failure).thenReturn(40L);
        when(bridge.encodeChat(40L, request.getChatParams(), request.getMessages(), false)).thenReturn("encoded");
        try {
            assertSame(failure, assertThrows(CompletionException.class, () -> service.encode(request)).getCause());
            request.setSpeechModels(null);
            assertEquals("encoded", service.encode(request));
            verify(bridge, times(2)).loadModel(t5.getPath(), 0);
        } finally {
            service.shutdown();
        }
    }

    /** A chat registration ignores companion speech weights even when the client supplies them. */
    @Test
    void ignoresSpeechCompanionsOnChatRegistration() {
        final var chat = registeredModel(10L, ModelPurpose.CHAT);
        final var request = speechPrompt(10L);
        request.setSpeechModels(new SpeechModels(null, 40L, 90L));
        when(bridge.loadModel(chat.getPath(), 0)).thenReturn(10L);
        when(bridge.generateChat(10L, request.getChatParams(), request.getMessages(), null)).thenReturn("reply");
        try {
            assertEquals("reply", service.generateTts(request));
            verify(catalog, never()).requireModel(40L);
            verify(catalog, never()).requireModel(90L);
        } finally {
            service.shutdown();
        }
    }

    /** Rejects either mismatched registration before evicting any resident weights. */
    @Test
    void verifiesBothSummaryRolesBeforeLoading() {
        registeredModel(10L, ModelPurpose.CHAT);
        registeredModel(20L, ModelPurpose.SUMMARY);
        assertThrows(IllegalArgumentException.class, () -> service.summarize(new SummaryRequest(10L, 10L, null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.summarize(new SummaryRequest(20L, 20L, null, null)));
        verifyNoInteractions(bridge);
    }

    /** If restoring chat also fails, the summary failure stays primary and both causes remain available. */
    @Test
    void preservesSummaryFailureWhenRestoringChatFails() {
        final var chat = registeredModel(10L, ModelPurpose.CHAT);
        final var summary = registeredModel(20L, ModelPurpose.SUMMARY);
        final var primary = new IllegalStateException("Summary unavailable");
        final var recovery = new IllegalStateException("Chat unavailable");
        when(bridge.loadModel(summary.getPath(), 0)).thenThrow(primary);
        when(bridge.loadModel(chat.getPath(), 0)).thenThrow(recovery);
        final var request = new SummaryRequest(20L, 10L, null, null);
        assertSame(primary, assertThrows(IllegalStateException.class, () -> service.summarize(request)));
        assertArrayEquals(new Throwable[] {recovery}, primary.getSuppressed());
    }
}
