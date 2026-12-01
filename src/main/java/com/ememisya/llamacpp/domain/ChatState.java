package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

/** Saved transcript with independent model settings and feature configuration. */
@Entity
// Keep the existing table and transcript links when upgrading.
@Table(name = "chat_params_log")
public class ChatState {

    /**
     * Primary key for the chat state.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Timestamp indicating when this chat state was created.
     */
    private LocalDateTime timestamp;

    /** Settings from a state saved without a registered model. */
    @OneToOne(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "chat_params_id")
    private ChatParams unassignedChatParams;

    /** Per-model settings from saves that predate registration snapshots. */
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinTable(name = "chat_state_model_params", joinColumns = @JoinColumn(name = "state_id"),
            inverseJoinColumns = @JoinColumn(name = "chat_params_id", unique = true))
    private Set<ChatParams> legacyModelChatParams = new LinkedHashSet<>();

    /** Registration copies owned exclusively by this saved state. */
    @OneToMany(mappedBy = "snapshotState", fetch = FetchType.EAGER, cascade = CascadeType.ALL, orphanRemoval = true)
    @Fetch(FetchMode.SELECT)
    private Set<ModelEntry> modelEntries = new LinkedHashSet<>();

    /** Model active when the snapshot was taken. */
    @OneToOne(fetch = FetchType.LAZY)
    private ModelEntry activeModel;

    /** Feature assignments owned by this state. */
    @OneToOne(cascade = CascadeType.ALL, orphanRemoval = true)
    private FeatureSlots featureSlots;

    /** Ordered model routing configuration owned by this state. */
    @OneToOne(cascade = CascadeType.ALL, orphanRemoval = true)
    private ChatFlow chatFlow;

    /** Ordered transcript owned by this state. */
    @OneToMany(fetch = FetchType.EAGER, cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinTable(name = "chat_state_messages",
            joinColumns = @JoinColumn(name = "state_id"),
            inverseJoinColumns = @JoinColumn(name = "message_id"))
    @OrderColumn(name = "message_order")
    private List<ChatMessage> messages = new ArrayList<>();


    /**
     * Default constructor required by JPA.
     */
    public ChatState() {
    }

    /**
     * Constructs a new chat state with an optional profile for an unassigned model.
     *
     * @param timestamp the creation timestamp of this chat state
     * @param unassignedChatParams settings from a conversation without a registered model
     */
    public ChatState(final LocalDateTime timestamp, final ChatParams unassignedChatParams) {
        this.timestamp = timestamp;
        this.unassignedChatParams = unassignedChatParams;
    }

    /**
     * Returns the primary key of this chat state.
     *
     * @return the chat state ID
     */
    public Long getId() {
        return id;
    }

    /** @param id saved state identifier */
    public void setId(final Long id) {
        this.id = id;
    }

    /**
     * Returns the timestamp when this chat state was created.
     *
     * @return the timestamp
     */
    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    /**
     * Sets the timestamp for this chat state.
     *
     * @param timestamp the timestamp to assign
     */
    public void setTimestamp(final LocalDateTime timestamp) {
        this.timestamp = timestamp;
    }

    /** @return settings for a conversation without a saved registration */
    @JsonIgnore
    public ChatParams getUnassignedChatParams() {
        return unassignedChatParams;
    }

    /** @param unassignedChatParams settings for a conversation without a saved registration */
    public void setUnassignedChatParams(final ChatParams unassignedChatParams) {
        this.unassignedChatParams = unassignedChatParams;
    }

    /** @return settings captured before registration snapshots were introduced */
    @JsonIgnore
    public Set<ChatParams> getLegacyModelChatParams() {
        return legacyModelChatParams;
    }

    /** @param legacyModelChatParams replacement legacy settings */
    public void setLegacyModelChatParams(final Set<ChatParams> legacyModelChatParams) {
        final Set<ChatParams> replacement = new LinkedHashSet<>(legacyModelChatParams);
        this.legacyModelChatParams.clear();
        this.legacyModelChatParams.addAll(replacement);
    }

    /** @return active model profile or the unassigned settings from an older save */
    @JsonIgnore
    public ChatParams getActiveChatParams() {
        return activeModel == null ? unassignedChatParams : activeModel.getDefaultChatParams();
    }

    /** @return the model registrations owned by this state */
    @JsonIgnore
    public Set<ModelEntry> getModelEntries() {
        return modelEntries;
    }

    /** @param entries replacement snapshot registrations */
    public void setModelEntries(final Set<ModelEntry> entries) {
        final Set<ModelEntry> replacement = new LinkedHashSet<>(entries);
        modelEntries.clear();
        replacement.forEach(this::addModelEntry);
    }

    /** @param model a model registration owned by this state */
    public void addModelEntry(final ModelEntry model) {
        model.setSnapshotState(this);
        modelEntries.add(model);
    }

    /** @return the registration active when this state was saved */
    @JsonIgnore
    public ModelEntry getActiveModel() {
        return activeModel;
    }

    /** @param activeModel the registration active when this state was saved */
    public void setActiveModel(final ModelEntry activeModel) {
        this.activeModel = activeModel;
    }

    /** @return feature assignments captured by this state */
    @JsonIgnore
    public FeatureSlots getFeatureSlots() {
        return featureSlots;
    }

    /** @param featureSlots snapshot feature assignments */
    public void setFeatureSlots(final FeatureSlots featureSlots) {
        this.featureSlots = featureSlots;
    }

    /** @return routing configuration captured by this state */
    @JsonIgnore
    public ChatFlow getChatFlow() {
        return chatFlow;
    }

    /** @param chatFlow snapshot routing configuration */
    public void setChatFlow(final ChatFlow chatFlow) {
        this.chatFlow = chatFlow;
    }

    /**
     * Returns the state's transcript.
     *
     * @return messages in conversation order
     */
    public List<ChatMessage> getMessages() {
        return messages;
    }

    /** @param messages replacement messages in conversation order */
    public void setMessages(final List<ChatMessage> messages) {
        final List<ChatMessage> replacement = new ArrayList<>(messages);
        this.messages.clear();
        this.messages.addAll(replacement);
    }
}
