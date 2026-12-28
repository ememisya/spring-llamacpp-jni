package com.ememisya.llamacpp.domain;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Saved display settings and in-memory portrait boundaries. */
class StatePreferencesTest {
    /**
     * @param locale browser language
     * @param theme browser theme
     * @param volume playback gain
     * @param model paused model identifier
     * @param threshold paused summary threshold
     */
    @ParameterizedTest
    @CsvSource({"es,dark,1,,", "en,blue,1,,", "en,dark,NaN,,", "en,dark,-0.1,,", "tr,light,1.1,,",
        "tr,light,1,4,", "en,light,0,,80"})
    void rejectsBrokenPreferences(final String locale, final String theme, final double volume,
            final Long model, final Integer threshold) {
        assertThrows(IllegalArgumentException.class, () -> new StatePreferences(locale, theme, volume, model,
                threshold, false, false, "", "", "", null, null, null, null));
    }

    /**
     * @param width source width
     * @param height source height
     * @return JPEG data URL without accessing user pictures
     * @throws IOException if the encoder fails
     */
    private static String portrait(final int width, final int height) throws IOException {
        final var data = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", data);
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(data.toByteArray());
    }

    /** @throws IOException on encoding failure */
    @Test
    void restoresNamesAndPicturesIndependentlyOfModelIds() throws IOException {
        final String picture = portrait(160, 160);
        final String name = "a".repeat(48);
        final var original = new StatePreferences("tr", "light", 0, 8L, 75, false, false,
                "", "", "", name, "Echo", picture, picture);
        final var remapped = original.restore(Map.of(8L, 17L));
        assertEquals(17L, remapped.pausedModelId());
        assertEquals(name, remapped.displayName());
        assertEquals("Echo", remapped.assistantName());
        assertEquals(picture, remapped.userAvatar());
        assertEquals(picture, remapped.assistantAvatar());
        final var missing = original.restore(Map.of(1L, 23L));
        assertNull(missing.pausedModelId());
        assertNull(missing.pausedTriggerPercent());
        assertEquals(name, missing.displayName());
    }

    /** @throws IOException on encoding failure */
    @Test
    void rejectsOversizedOrNonJpegPortraits() throws IOException {
        for (final String bad : new String[]{"data:image/png;base64,AA==", "data:image/jpeg;base64,AA==",
                "data:image/jpeg;base64,!", "x".repeat(65537), portrait(161, 12), portrait(12, 161)}) {
            assertThrows(IllegalArgumentException.class, () -> new StatePreferences("en", "dark", 1, null,
                    null, false, false, "", "", "", null, null, null, bad));
        }
    }

    /** @param user which of the two names is too long */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void limitsBothNames(final boolean user) {
        final String name = "x".repeat(49);
        assertThrows(IllegalArgumentException.class, () -> new StatePreferences("en", "dark", 1, null, null,
                false, false, "", "", "", user ? name : null, user ? null : name, null, null));
    }
}
