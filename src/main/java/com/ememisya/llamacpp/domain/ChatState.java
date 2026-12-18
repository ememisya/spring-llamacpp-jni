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
@Table(name = "chat_state")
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

    /** Ordered summaries owned by this state. */
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "state_id")
    @OrderColumn(name = "summary_order")
    private List<ChatSummary> summaries = new ArrayList<>();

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

    /**
     * Returns the timestamp when this chat state was created.
     *
     * @return the timestamp
     */
    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    /**
     * Reads the stand-alone profile saved before a model was selected.
     *
     * @return settings for a conversation without a saved registration
     */
    @JsonIgnore
    public ChatParams getUnassignedChatParams() {
        return unassignedChatParams;
    }

    /**
     * Lists the independent model copies used to restore this snapshot.
     *
     * @return the model registrations owned by this state
     */
    @JsonIgnore
    public Set<ModelEntry> getModelEntries() {
        return modelEntries;
    }

    /**
     * Links both sides of the snapshot ownership relationship.
     *
     * @param model a model registration owned by this state
     */
    public void addModelEntry(final ModelEntry model) {
        model.setSnapshotState(this);
        modelEntries.add(model);
    }

    /**
     * Resolves the selected model within the snapshot's catalog.
     *
     * @return the registration active when this state was saved
     */
    @JsonIgnore
    public ModelEntry getActiveModel() {
        return activeModel;
    }

    /**
     * Records which saved registration to select on restore.
     *
     * @param activeModel the registration active when this state was saved
     */
    public void setActiveModel(final ModelEntry activeModel) {
        this.activeModel = activeModel;
    }

    /**
     * Reads the feature selection as it was when the conversation was saved.
     *
     * @return feature assignments captured by this state
     */
    @JsonIgnore
    public FeatureSlots getFeatureSlots() {
        return featureSlots;
    }

    /**
     * Attaches the independently stored feature configuration.
     *
     * @param featureSlots snapshot feature assignments
     */
    public void setFeatureSlots(final FeatureSlots featureSlots) {
        this.featureSlots = featureSlots;
    }

    /**
     * Reads the model routing rules captured with the transcript.
     *
     * @return routing configuration captured by this state
     */
    @JsonIgnore
    public ChatFlow getChatFlow() {
        return chatFlow;
    }

    /**
     * Associates the snapshot with its own copy of the routing rules.
     *
     * @param chatFlow snapshot routing configuration
     */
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

    /**
     * Lists the groups of messages represented by editable summaries.
     *
     * @return summaries in creation order
     */
    @JsonIgnore
    public List<ChatSummary> getSummaries() {
        return summaries;
    }
}
