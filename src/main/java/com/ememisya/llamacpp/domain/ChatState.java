package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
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
import org.jspecify.annotations.Nullable;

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

    /** Optional user-supplied title. */
    @Column(length = 160)
    private String name;

    /** Browser settings and drafts captured with the conversation. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_state_preferences", joinColumns = @JoinColumn(name = "state_id"),
            inverseJoinColumns = @JoinColumn(name = "preferences_id"))
    @OrderColumn(name = "preference_order")
    private List<StatePreferences> preferences = new ArrayList<>();

    /** Images attached to an unsent image prompt. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_state_draft_references", joinColumns = @JoinColumn(name = "state_id"),
            inverseJoinColumns = @JoinColumn(name = "reference_id"))
    @OrderColumn(name = "reference_index")
    private List<DraftReference> draftReferences = new ArrayList<>();

    /** Settings from a state saved without a registered model. */
    @OneToOne(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "chat_params_id")
    private ChatParams unassignedChatParams;

    /** Registration copies owned exclusively by this saved state. */
    @OneToMany(mappedBy = "savedState", fetch = FetchType.EAGER, cascade = CascadeType.ALL, orphanRemoval = true)
    @Fetch(FetchMode.SELECT)
    private Set<ModelEntry> modelEntries = new LinkedHashSet<>();

    /** Browser selection in the source catalog, remapped when restoring. */
    private Long selectedModelId;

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

    /** @return display name or null for an unnamed save */
    public @Nullable String getName() {
        return name;
    }

    /**
     * @param name user-supplied name
     * @return trimmed name, or null for the default title
     */
    public static String normalizeName(final String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        final String trimmed = name.strip();
        if (trimmed.length() > 160) {
            throw new IllegalArgumentException("Enter a saved state name of up to 160 characters");
        }
        return trimmed;
    }

    /**
     * @param title display name
     * @param settings browser settings and drafts
     * @param references unsent image attachments
     */
    public void configure(final String title, final StatePreferences settings, final List<DraftReference> references) {
        name = normalizeName(title);
        preferences.clear();
        if (settings != null) {
            preferences.add(settings);
        }
        final List<DraftReference> attachments = references == null ? List.of() : List.copyOf(references);
        draftReferences.clear();
        draftReferences.addAll(attachments);
    }

    /** @return browser state saved with this conversation */
    public @Nullable StatePreferences getPreferences() {
        return preferences.isEmpty() ? null : preferences.get(0);
    }

    /** @return linked preferences in priority order, with the first used on restore */
    @JsonIgnore
    public List<StatePreferences> getPreferenceProfiles() {
        return preferences;
    }

    /** @return ordered attachments in the image prompt draft */
    @JsonIgnore
    public List<DraftReference> getDraftReferences() {
        return draftReferences;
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
     * Lists the independent model copies used to restore this saved state.
     *
     * @return the model registrations owned by this state
     */
    @JsonIgnore
    public Set<ModelEntry> getModelEntries() {
        return modelEntries;
    }

    /**
     * Links both sides of the saved state ownership relationship.
     *
     * @param model a model registration owned by this state
     */
    public void addModelEntry(final ModelEntry model) {
        model.setSavedState(this);
        modelEntries.add(model);
    }

    /**
     * Resolves the selected model within the saved state's catalog.
     *
     * @return the registration active when this state was saved
     */
    @JsonIgnore
    public Long getSelectedModelId() {
        return selectedModelId;
    }

    /**
     * Records which saved registration to select on restore.
     *
     * @param selectedModelId the registration active when this state was saved
     */
    public void setSelectedModelId(final Long selectedModelId) {
        this.selectedModelId = selectedModelId;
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
     * @param featureSlots saved feature assignments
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
     * Associates the saved state with its own copy of the routing rules.
     *
     * @param chatFlow saved routing configuration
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
