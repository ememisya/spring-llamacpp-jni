package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ImageDetails;
import com.ememisya.llamacpp.domain.FluxParams;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.model.ChatRequest;
import com.ememisya.llamacpp.model.ImageRequest;
import com.ememisya.llamacpp.model.ScenePromptRequest;
import com.ememisya.llamacpp.model.SummaryRequest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Model-free tests for the two image input formats. */
class ImageInputsTest {
    /** A mixed transcript supplies only text to chat, summary and scene models. */
    @Test
    void excludesImageMessagesFromTextRequests() {
        final var text = new ChatMessage(ChatMessageRole.USER, "Hello");
        final var oldImage = new ChatMessage(ChatMessageRole.ASSISTANT, "Image");
        oldImage.setImagePng("iVBORw0KGgo=");
        final var image = new ChatMessage(ChatMessageRole.ASSISTANT, "Image");
        image.setImageDetails(new ImageDetails("Sky", "Blue", null, null, null, null, null, null));
        final var messages = List.of(oldImage, text, image);
        final var chat = new ChatRequest();
        chat.setMessages(messages);
        assertEquals(List.of(text), chat.getMessages());
        assertEquals(List.of(text), new SummaryRequest(1, 2, null, messages).messages());
        assertEquals(List.of(text), new ScenePromptRequest(messages, null).messages());
        assertThrows(IllegalArgumentException.class, () -> new ScenePromptRequest(List.of(oldImage, image), "System"));
    }

    /** A system template alone cannot describe the current conversation. */
    @Test
    void rejectsMissingOrMalformedSceneContext() {
        assertThrows(IllegalArgumentException.class, () -> new ScenePromptRequest(null, null));
        assertThrows(IllegalArgumentException.class, () -> new ScenePromptRequest(Collections.singletonList(null), null));
        assertThrows(IllegalArgumentException.class, () -> new ScenePromptRequest(List.of(), "System"));
        for (final var message : List.of(new ChatMessage(null, "A ship"), new ChatMessage(ChatMessageRole.USER, null),
                new ChatMessage(ChatMessageRole.ASSISTANT, "  \n"))) {
            assertThrows(IllegalArgumentException.class, () -> new ScenePromptRequest(List.of(message), "System"));
        }
    }

    /** A restored catalog can have a new transformer ID without changing saved data. */
    @Test
    void restoresImageRegistration() {
        final var image = new ChatMessage(ChatMessageRole.ASSISTANT, "Image");
        image.setImageDetails(new ImageDetails("Sky", "Blue", "clouds", 8L, "Model", ModelPurpose.FLUX_2, null, true));
        image.setImageReferences(List.of("first"));
        final var restored = image.restoreImageModel(Map.of(8L, 12L));
        assertEquals(8L, image.getImageDetails().modelId());
        assertEquals(12L, restored.getImageDetails().modelId());
        assertEquals("clouds", restored.getImageDetails().negativePrompt());
        assertEquals("Blue", restored.getImageDetails().originalPrompt());
        assertEquals(Boolean.TRUE, restored.getImageDetails().imageToImage());
        assertEquals(image.getImageReferences(), restored.getImageReferences());
    }

    /** Verifies the standard CLIP-L vocabulary and EOS position. */
    @Test
    void tokenizesClipText() {
        assertArrayEquals(new int[]{49406, 3306, 1002, 49407}, ClipTokenizer.encode("Hello world"));
        final int[] longText = ClipTokenizer.encode("a ".repeat(90));
        assertEquals(77, longText.length);
        assertEquals(49407, longText[76]);
    }

    /** IDs are one-based, independent of mention order and distinct from email addresses. */
    @Test
    void resolvesReferenceMentions() {
        final String prompt = "Use @image10, then @image1 and @image10. Mail x@image1.org or @image1test.";
        assertEquals(List.of("10", "1", "10"), ImageReferences.mentions(prompt));
        assertEquals("Use image 10, then image 1 and image 10. Mail x@image1.org or @image1test.",
                ImageReferences.resolve(prompt, 2, 10));
        assertEquals("the second image and the first image", ImageReferences.resolve("@image2 and @image1", 3, 2));
        assertEquals("Edit the reference image", ImageReferences.resolve("Edit @image1", 1, 1));
        for (final var id : List.of("@image0", "@image?", "@image3", "@image999999999999")) {
            assertThrows(IllegalArgumentException.class, () -> ImageReferences.resolve(id, 2, 2));
        }
        assertThrows(IllegalArgumentException.class, () -> ImageReferences.resolve("@image1", 2, 0));
    }

    /** @throws IOException if the PNG fixture cannot be written */
    @Test
    void boundsReferenceCountAndPatchGrid() throws IOException {
        final var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(514, 514, BufferedImage.TYPE_INT_ARGB), "png", png);
        final String encoded = Base64.getEncoder().encodeToString(png.toByteArray());
        final var input = new ImageRequest(" Sky ", "  clouds ", Collections.nCopies(10, encoded), false);
        final var params = new FluxParams(768, 384, 4, 6.5f, 1, null);
        final var refs = ImageReferences.prepare(input, ModelPurpose.FLUX, params);
        assertEquals("Sky", input.prompt());
        assertEquals("clouds", input.negativePrompt());
        final var source = new ImageRequest("Sky", null, List.of(encoded), true);
        final var reference = new ImageRequest("Sky", null, List.of(encoded), false);
        final var initial = ImageReferences.prepare(source, ModelPurpose.FLUX_1, params);
        assertEquals(1, initial.length);
        assertEquals(768, initial[0][0]);
        assertEquals(384, initial[0][1]);
        assertEquals(2 + 768 * 384, initial[0].length);
        assertThrows(IllegalArgumentException.class,
                () -> ImageReferences.prepare(input, ModelPurpose.FLUX_1, params));
        assertThrows(IllegalArgumentException.class, () -> new ImageRequest("Sky", null, null, true));
        assertThrows(IllegalArgumentException.class, () -> new ImageRequest("Sky", null, input.references(), true));
        assertThrows(IllegalArgumentException.class, () -> ImageReferences.prepare(source, ModelPurpose.FLUX, params));
        for (final var purpose : List.of(ModelPurpose.FLUX_1, ModelPurpose.FLUX_2_KLEIN, ModelPurpose.FLUX_2_KLEIN_BASE, ModelPurpose.FLUX_2)) {
            assertArrayEquals(initial[0], ImageReferences.prepare(source, purpose, params)[0]);
            final var single = ImageReferences.prepare(reference, purpose, params);
            assertEquals(512, single[0][0]);
            assertEquals(512, single[0][1]);
        }
        for (final var purpose : List.of(ModelPurpose.FLUX_2_KLEIN, ModelPurpose.FLUX_2_KLEIN_BASE, ModelPurpose.FLUX_2)) {
            final int limit = purpose == ModelPurpose.FLUX_2 ? 10 : 4;
            final var batch = new ImageRequest("sky", null, Collections.nCopies(limit, encoded), false);
            final var multi = ImageReferences.prepare(batch, purpose, params);
            assertEquals(limit, multi.length);
            assertEquals(limit == 10 ? 160 : 256, multi[0][0]);
            assertEquals(multi[0][0], multi[0][1]);
            assertThrows(IllegalArgumentException.class,
                    () -> ImageReferences.prepare(new ImageRequest("sky", null, Collections.nCopies(limit + 1, encoded), false), purpose, params));
        }
        assertEquals(10, refs.length);
        assertEquals(160, refs[0][0]);
        assertEquals(160, refs[0][1]);
        assertEquals(0xffffffff, refs[0][2]);
        assertThrows(IllegalArgumentException.class, () -> new ImageRequest("sky", null, Collections.nCopies(11, encoded), false));
        assertThrows(IllegalArgumentException.class, () ->
                ImageReferences.prepare(new ImageRequest("sky", null, List.of("AAAA"), false), ModelPurpose.FLUX, params));
    }
}
