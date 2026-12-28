package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Browser settings that belong to the conversation across devices. */
@Entity
@Table(name = "state_preferences")
@Immutable
public class StatePreferences extends SharedEntity {

    /** Application language. */
    private String locale;

    /** Preferred color scheme. */
    private String theme;

    /** Playback volume between zero and one. */
    private double audioVolume;

    /** Summary registration paused by the user. */
    private Long pausedModelId;

    /** Threshold at which summarization was paused. */
    private Integer pausedTriggerPercent;

    /** Whether the image composer is selected. */
    private boolean imageMode;

    /** Whether to use the first draft image as an initial image. */
    private boolean imageToImage;

    /** Unsent chat text. */
    @Lob
    private String textDraft;

    /** Unsent image prompt. */
    @Lob
    private String imageDraft;

    /** Unsent negative prompt. */
    @Lob
    private String negativePrompt;

    /** User-facing name, independent of the session username. */
    private String displayName;

    /** The assistant's display name, independent of model and account identity. */
    private String assistantName;

    /** Small user portrait stored with the snapshot. */
    @Lob
    private String userAvatar;

    /** Small assistant portrait stored with the snapshot. */
    @Lob
    private String assistantAvatar;

    /**
     * @param restoredIds original registration IDs mapped to their restored IDs
     * @return settings with the summary pause linked to its restored registration
     */
    public StatePreferences restore(final Map<Long, Long> restoredIds) {
        if (pausedModelId == null || restoredIds.isEmpty()) {
            return this;
        }
        final Long restored = restoredIds.get(pausedModelId);
        return new StatePreferences(locale, theme, audioVolume, restored, restored == null ? null : pausedTriggerPercent,
                imageMode, imageToImage, textDraft, imageDraft, negativePrompt, displayName, assistantName, userAvatar, assistantAvatar);
    }

    /** Constructor for JPA. */
    protected StatePreferences() {
    }

    /**
     * @param locale application language
     * @param theme preferred color scheme
     * @param audioVolume playback volume between zero and one
     * @param pausedModelId summary registration paused by the user
     * @param pausedTriggerPercent threshold at which summarization was paused
     * @param imageMode whether the image composer is selected
     * @param imageToImage whether to use the first draft image as an initial image
     * @param textDraft unsent chat text
     * @param imageDraft unsent image prompt
     * @param negativePrompt unsent negative prompt
     * @param userAvatar user portrait data URL
     * @param assistantAvatar assistant portrait data URL
     * @param displayName optional user-facing name
     * @param assistantName display name for the assistant
     */
    @JsonCreator
    public StatePreferences(
            @JsonProperty("locale") final String locale,
            @JsonProperty("theme") final String theme,
            @JsonProperty("audioVolume") final double audioVolume,
            @JsonProperty("pausedModelId") final Long pausedModelId,
            @JsonProperty("pausedTriggerPercent") final Integer pausedTriggerPercent,
            @JsonProperty("imageMode") final boolean imageMode,
            @JsonProperty("imageToImage") final boolean imageToImage,
            @JsonProperty("textDraft") final String textDraft,
            @JsonProperty("imageDraft") final String imageDraft,
            @JsonProperty("negativePrompt") final String negativePrompt,
            @JsonProperty("displayName") final String displayName,
            @JsonProperty("assistantName") final String assistantName,
            @JsonProperty("userAvatar") final String userAvatar,
            @JsonProperty("assistantAvatar") final String assistantAvatar) {
        if (!("en".equals(locale) || "tr".equals(locale)) || !("light".equals(theme) || "dark".equals(theme))
                || !Double.isFinite(audioVolume) || audioVolume < 0 || audioVolume > 1
                || (pausedModelId == null) != (pausedTriggerPercent == null)) {
            throw new IllegalArgumentException("Invalid saved state preferences");
        }
        this.locale = locale;
        this.theme = theme;
        this.audioVolume = audioVolume;
        this.pausedModelId = pausedModelId;
        this.pausedTriggerPercent = pausedTriggerPercent;
        this.imageMode = imageMode;
        this.imageToImage = imageToImage;
        this.textDraft = textDraft;
        this.imageDraft = imageDraft;
        this.negativePrompt = negativePrompt;
        if (assistantName != null && assistantName.length() > 48) {
            throw new IllegalArgumentException("Choose a shorter assistant name");
        }
        if (displayName != null && displayName.length() > 48) {
            throw new IllegalArgumentException("Choose a shorter display name");
        }
        this.displayName = displayName;
        this.assistantName = assistantName;
        this.userAvatar = avatar(userAvatar);
        this.assistantAvatar = avatar(assistantAvatar);
    }

    /** @return application language */
    @JsonProperty("locale")
    public String locale() {
        return locale;
    }

    /** @return preferred color scheme */
    @JsonProperty("theme")
    public String theme() {
        return theme;
    }

    /** @return playback volume between zero and one */
    @JsonProperty("audioVolume")
    public double audioVolume() {
        return audioVolume;
    }

    /** @return summary registration paused by the user */
    @JsonProperty("pausedModelId")
    public @Nullable Long pausedModelId() {
        return pausedModelId;
    }

    /** @return threshold at which summarization was paused */
    @JsonProperty("pausedTriggerPercent")
    public @Nullable Integer pausedTriggerPercent() {
        return pausedTriggerPercent;
    }

    /** @return whether the image composer is selected */
    @JsonProperty("imageMode")
    public boolean imageMode() {
        return imageMode;
    }

    /** @return whether to use the first draft image as an initial image */
    @JsonProperty("imageToImage")
    public boolean imageToImage() {
        return imageToImage;
    }

    /** @return unsent chat text */
    @JsonProperty("textDraft")
    public String textDraft() {
        return textDraft;
    }

    /** @return unsent image prompt */
    @JsonProperty("imageDraft")
    public String imageDraft() {
        return imageDraft;
    }

    /** @return unsent negative prompt */
    @JsonProperty("negativePrompt")
    public String negativePrompt() {
        return negativePrompt;
    }

    /**
     * Accept only small raster portraits. Check dimensions before decoding pixels.
     * @param url optional JPEG data URL
     * @return validated portrait or null
     */
    private static String avatar(final String url) {
        if (url == null) {
            return null;
        }
        final String prefix = "data:image/jpeg;base64,";
        if (url.length() > 65536 || !url.startsWith(prefix)) {
            throw new IllegalArgumentException("Use a small JPEG portrait");
        }
        final byte[] bytes = Base64.getDecoder().decode(url.substring(prefix.length()));
        final var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(input);
            if (reader.getWidth(0) > 160 || reader.getHeight(0) > 160) {
                throw new IllegalArgumentException("Portrait exceeds 160 pixels");
            }
            reader.read(0);
            return url;
        } catch (final IOException error) {
            throw new IllegalArgumentException("Invalid JPEG portrait", error);
        } finally {
            reader.dispose();
        }
    }

    /** @return optional display name separate from the sign-in username */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("displayName")
    public String displayName() {
        return displayName;
    }

    /** @return the assistant display name */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("assistantName")
    public String assistantName() {
        return assistantName;
    }

    /** @return user portrait without any username */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("userAvatar")
    public String userAvatar() {
        return userAvatar;
    }

    /** @return assistant portrait */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("assistantAvatar")
    public String assistantAvatar() {
        return assistantAvatar;
    }
}
