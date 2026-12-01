package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.ChatMessageRole;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.FetchType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** Classifier scores associated with this assistant message. */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SELECT)
    @CollectionTable(name = "chat_message_emotion", joinColumns = @JoinColumn(name = "message_id"))
    @MapKeyColumn(name = "category", length = 32)
    @Column(name = "score", nullable = false)
    private Map<String, Double> emotion = new LinkedHashMap<>();

    /** Generated speech clips in playback order. */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SELECT)
    @CollectionTable(name = "chat_message_audio", joinColumns = @JoinColumn(name = "message_id"))
    @OrderColumn(name = "clip_order")
    @Column(name = "clip", nullable = false)
    @Lob
    private List<String> audio = new ArrayList<>();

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

    /** @param source message to copy without its database ID */
    public ChatMessage(final ChatMessage source) {
        this(source.getRole(), source.getContent());
        setEmotion(source.getEmotion());
        setAudio(source.getAudio());
    }

    /** @return classifier scores */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, Double> getEmotion() {
        return emotion;
    }

    /** @param emotion replacement classifier scores */
    public void setEmotion(final Map<String, Double> emotion) {
        final Map<String, Double> replacement = emotion == null ? Map.of() : new LinkedHashMap<>(emotion);
        this.emotion.clear();
        this.emotion.putAll(replacement);
    }

    /** @return generated clips in playback order */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<String> getAudio() {
        return audio;
    }

    /** @param audio replacement generated clips */
    public void setAudio(final List<String> audio) {
        final List<String> replacement = audio == null ? List.of() : new ArrayList<>(audio);
        this.audio.clear();
        this.audio.addAll(replacement);
    }

    /**
     * Returns the primary key of this message.
     *
     * @return the message ID
     */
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
     * Sets the id.
     *
     * @param id the id to assign
     */
    public void setId(final Long id) {
        this.id = id;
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
