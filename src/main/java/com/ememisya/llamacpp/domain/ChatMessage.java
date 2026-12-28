package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

/**
 * Represents a single chat message belonging to a saved chat state.
 *
 * <p>
 * This entity stores the role and content of a message in a fully relational
 * structure, enabling efficient querying and persistence without relying on
 * JSON serialization. It is intentionally decoupled from Spring AI's
 * {@code Message} interface to avoid framework coupling and maintain a clean
 * domain model.</p>
 */
@Entity
@Table(name = "chat_message")
public class ChatMessage {

    /**
     * Primary key for the chat message.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * The role of the message (SYSTEM, USER, ASSISTANT).
     *
     * <p>
     * Stored as a string enum for readability and portability across database
     * engines.</p>
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ChatMessageRole role;

    /**
     * The raw text content of the message.
     */
    @Lob
    @Column(nullable = false)
    private String content;

    /** Optional base64 PNG kept separate from the text used for inference. */
    @Lob
    private String imagePng;

    /** Generation details are available even before the browser restores cached pixels. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_message_image_details", joinColumns = @JoinColumn(name = "message_id"),
            inverseJoinColumns = @JoinColumn(name = "details_id"))
    @OrderColumn(name = "details_order")
    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 32)
    private List<ImageDetails> imageSnapshots = new ArrayList<>();

    /** Ordered FLUX input images used for this generation. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "chat_message_reference", joinColumns = @JoinColumn(name = "message_id"))
    @OrderColumn(name = "reference_index")
    @BatchSize(size = 32)
    @Lob
    @Column(name = "image_base64")
    private List<String> imageReferences = new ArrayList<>();

    /** Ordered clips for replay on a different device. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "chat_message_audio", joinColumns = @JoinColumn(name = "message_id"))
    @OrderColumn(name = "clip_index")
    @BatchSize(size = 32)
    @Lob
    @Column(name = "audio_data")
    private List<String> audio = new ArrayList<>();

    /** Classifier scores associated with this assistant message. */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SELECT)
    @CollectionTable(name = "chat_message_emotion", joinColumns = @JoinColumn(name = "message_id"))
    @MapKeyColumn(name = "category", length = 32)
    @Column(name = "score", nullable = false)
    private Map<String, Double> emotion = new LinkedHashMap<>();

    /** Sentence-level classifier scores for this message, ordered by the original text. */
    @OneToMany(fetch = FetchType.EAGER, cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "message_id")
    @OrderBy("start ASC")
    @BatchSize(size = 32)
    private List<ChatSentenceEmotion> sentenceEmotions = new ArrayList<>();

    /**
     * Default constructor required by JPA.
     */
    public ChatMessage() {
    }

    /**
     * Constructs a new chat message entity.
     *
     * @param role the message role
     * @param text the message content
     */
    public ChatMessage(
            final ChatMessageRole role,
            final String text
    ) {
        this.role = role;
        this.content = text;
    }

    /**
     * Creates an independent transcript entry including its classification results.
     *
     * @param source message to copy without its database ID
     */
    public ChatMessage(final ChatMessage source) {
        this(source.getRole(), source.getContent());
        setImagePng(source.getImagePng());
        imageSnapshots.addAll(source.getImageSnapshots());
        setImageReferences(source.getImageReferences());
        setAudio(source.getAudio());
        setEmotion(source.getEmotion());
        setSentenceEmotions(source.getSentenceEmotions());
    }

    /**
     * Maps the captured transformer to a restored registration without changing the saved transcript.
     * @param restoredIds original and restored registration IDs
     * @return this message if unchanged, or a copy for the restored view
     */
    public ChatMessage restoreImageModel(final Map<Long, Long> restoredIds) {
        final ImageDetails details = getImageDetails();
        if (details == null || details.modelId() == null) {
            return this;
        }
        final Long restored = restoredIds.get(details.modelId());
        if (restored == null || restored.equals(details.modelId())) {
            return this;
        }
        final ChatMessage copy = new ChatMessage(this);
        copy.id = getId();
        copy.setImageDetails(new ImageDetails(details.prompt(), details.originalPrompt(), details.negativePrompt(), restored,
                details.model(), details.purpose(), details.params(), details.imageToImage()));
        return copy;
    }

    /**
     * Reads an image attachment.
     * @return base64 PNG, or null for text messages
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getImagePng() {
        return imagePng;
    }

    /**
     * Stores the assistant image with its transcript.
     * @param imagePng base64 PNG
     */
    public void setImagePng(final String imagePng) {
        this.imagePng = imagePng;
    }

    /** @return the original image prompt and settings, if recorded */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public ImageDetails getImageDetails() {
        return imageSnapshots.isEmpty() ? null : imageSnapshots.get(0);
    }

    /** @return image generation records in priority order */
    @JsonIgnore
    public List<ImageDetails> getImageSnapshots() {
        return imageSnapshots;
    }

    /** @param imageDetails the image generation snapshot */
    public void setImageDetails(final ImageDetails imageDetails) {
        if (imageDetails == null) {
            imageSnapshots.clear();
        } else if (imageSnapshots.isEmpty()) {
            imageSnapshots.add(imageDetails);
        } else {
            imageSnapshots.set(0, imageDetails);
        }
    }

    /** @return ordered audio data URLs for playback */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<String> getAudio() {
        return audio;
    }

    /** @param clips ordered embedded audio for this reply */
    public void setAudio(final List<String> clips) {
        if (clips != null && clips.stream().anyMatch(clip -> clip == null || !clip.startsWith("data:audio/"))) {
            throw new IllegalArgumentException("Saved audio must be embedded");
        }
        audio = clips == null ? new ArrayList<>() : new ArrayList<>(clips);
    }

    /** @return ordered base64 reference images */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<String> getImageReferences() {
        return imageReferences;
    }

    /** @param imageReferences ordered inputs for the generated image */
    public void setImageReferences(final List<String> imageReferences) {
        final var replacement = imageReferences == null ? List.<String>of() : List.copyOf(imageReferences);
        this.imageReferences.clear();
        this.imageReferences.addAll(replacement);
    }

    /** @return whether this entry belongs to the image pipeline */
    public boolean hasImage() {
        return imagePng != null || !imageSnapshots.isEmpty();
    }

    /**
     * Reads the classification for the whole reply.
     *
     * @return classifier scores
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, Double> getEmotion() {
        return emotion;
    }

    /**
     * Replaces the message scores while retaining the managed map.
     *
     * @param emotion replacement classifier scores
     */
    public void setEmotion(final Map<String, Double> emotion) {
        final Map<String, Double> replacement = emotion == null ? Map.of() : new LinkedHashMap<>(emotion);
        this.emotion.clear();
        this.emotion.putAll(replacement);
    }

    /**
     * Reads classifications aligned to ranges of the message text.
     *
     * @return sentence-level classifier scores
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<ChatSentenceEmotion> getSentenceEmotions() {
        return sentenceEmotions;
    }

    /**
     * Copies each sentence and its scores into the message.
     *
     * @param sentenceEmotions replacement sentence scores
     */
    public void setSentenceEmotions(final List<ChatSentenceEmotion> sentenceEmotions) {
        final List<ChatSentenceEmotion> replacement = sentenceEmotions == null ? List.of()
                : sentenceEmotions.stream().map(ChatSentenceEmotion::new).toList();
        this.sentenceEmotions.clear();
        this.sentenceEmotions.addAll(replacement);
    }

    /**
     * Returns the primary key of this message.
     *
     * @return the message ID
     */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Long getId() {
        return id;
    }

    /**
     * Returns the message role as a string.
     *
     * @return the role name
     */
    public ChatMessageRole getRole() {
        return role;
    }

    /**
     * Sets the message role.
     *
     * @param role the role to assign
     */
    public void setRole(final ChatMessageRole role) {
        this.role = role;
    }

    /**
     * Returns the raw content of the message.
     *
     * @return the message content
     */
    public String getContent() {
        return content;
    }

    /**
     * Sets the raw content of the message.
     *
     * @param content the content to assign
     */
    public void setContent(final String content) {
        this.content = content;
    }
}
