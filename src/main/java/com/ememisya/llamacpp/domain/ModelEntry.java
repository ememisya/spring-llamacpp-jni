package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** Catalog entry for a model file and its model-loading configuration. */
@Entity
@Table(name = "model_entry")
public class ModelEntry {
    /** Only working rows have an owner. Saved copies are shared across workspaces. */
    @Column(length = 160, updatable = false)
    private String workspace;

    /**
     * Assigns this new working row to the current catalog.
     * @param owner normalized working catalog identifier
     * @return the new working row
     */
    public ModelEntry forWorkspace(final String owner) {
        workspace = owner;
        return this;
    }


    /** Stable model identifier. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Display label. */
    @Column(nullable = false)
    @Patchable
    private String label;

    /** Model path on the application host. */
    @Column(nullable = false, length = 4096)
    @Patchable
    private String path;

    /** Number of layers to offload. */
    @Column(nullable = false)
    @Patchable
    private int gpuLayers;

    /** Feature this model serves. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    @Patchable
    @NotNull
    private ModelPurpose purpose;

    /** Optional reusable generation settings. */
    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private ChatParams defaultChatParams;

    /** Settings available to summary registrations. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "model_entry_summary_params", joinColumns = @JoinColumn(name = "model_entry_id"),
            inverseJoinColumns = @JoinColumn(name = "summary_params_id"))
    @OrderColumn(name = "profile_order")
    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 32)
    private List<SummaryParams> summaryProfiles = new ArrayList<>();

    /** Instructions available to scene prompt registrations. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "model_entry_scene_prompt_params", joinColumns = @JoinColumn(name = "model_entry_id"),
            inverseJoinColumns = @JoinColumn(name = "scene_prompt_params_id"))
    @OrderColumn(name = "profile_order")
    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 32)
    private List<ScenePromptParams> scenePromptProfiles = new ArrayList<>();

    /** Settings available to speech registrations. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "model_entry_tts_params", joinColumns = @JoinColumn(name = "model_entry_id"),
            inverseJoinColumns = @JoinColumn(name = "tts_params_id"))
    @OrderColumn(name = "profile_order")
    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 32)
    private List<TtsParams> ttsProfiles = new ArrayList<>();

    /** The working registration and each saved state own distinct audio rows. */
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "voice_sample_id", unique = true)
    private VoiceSample voiceSample;

    /** Output settings available to the image transformer. */
    @ManyToMany(fetch = FetchType.EAGER, cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "model_entry_flux_params", joinColumns = @JoinColumn(name = "model_entry_id"),
            inverseJoinColumns = @JoinColumn(name = "flux_params_id"))
    @OrderColumn(name = "profile_order")
    @Fetch(FetchMode.SELECT)
    @BatchSize(size = 32)
    private List<FluxParams> fluxProfiles = new ArrayList<>();

    /** Multiplier on the adapter's low-rank updates. */
    @Patchable
    private Float adapterWeight;

    /** Speech descriptions in priority order, including on saved copies. */
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "model_entry_id")
    @OrderColumn(name = "rule_order")
    private List<TtsDescriptionRule> ttsDescriptionRules = new ArrayList<>();

    /** Saved state that owns this copy, or null for a working catalog entry. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "snapshot_state_id")
    private ChatState savedState;

    /** Original catalog identifier for a copy or a recreated registration. */
    private Long sourceModelId;

    /** Catalog position captured in a saved state or restored to the working catalog. */
    private Integer catalogOrder;

    /** Constructor for JPA. */
    protected ModelEntry() {
    }

    /**
     * Creates a model entry.
     *
     * @param label display label
     * @param path path on the application host
     * @param gpuLayers offloaded layers
     * @param purpose application feature
     */
    public ModelEntry(final String label, final String path, final int gpuLayers,
            final ModelPurpose purpose) {
        configure(label, path, gpuLayers, purpose);
    }

    /**
     * Updates the model-loading settings.
     *
     * @param label display label
     * @param path path on the application host
     * @param gpuLayers offloaded layers
     * @param purpose application feature
     */
    public void configure(final String label, final String path, final int gpuLayers,
            final ModelPurpose purpose) {
        this.label = label;
        this.path = path;
        this.gpuLayers = gpuLayers;
        if (this.purpose != purpose) {
            voiceSample = null;
        }
        this.purpose = purpose;
        if (purpose == ModelPurpose.SUMMARY && summaryProfiles.isEmpty()) {
            summaryProfiles.add(SummaryParams.defaults());
        }
        if (purpose == ModelPurpose.SCENE_PROMPT && scenePromptProfiles.isEmpty()) {
            scenePromptProfiles.add(ScenePromptParams.defaults());
        }
        if (purpose.slotPurpose() == ModelPurpose.TTS && ttsProfiles.isEmpty()) {
            ttsProfiles.add(purpose.usesAudioProjector() ? TtsParams.projectedDefaults() : TtsParams.defaults());
        }
        if (purpose.fluxVersion() != 0 && fluxProfiles.isEmpty()) {
            fluxProfiles.add(FluxParams.defaults(purpose));
        }
    }

    /**
     * Identifies a registration independently of its display name.
     *
     * @return stable model ID
     */
    public Long getId() {
        return id;
    }

    /**
     * Reads the name shown in the model picker.
     *
     * @return display label
     */
    public String getLabel() {
        return label;
    }

    /**
     * Locates the model file for native loading.
     *
     * @return path on the application host
     */
    public String getPath() {
        return path;
    }

    /**
     * Reads the layer offload policy for this registration.
     *
     * @return offloaded layer count
     */
    public int getGpuLayers() {
        return gpuLayers;
    }

    /**
     * Identifies the inference stage served by this model.
     *
     * @return application feature
     */
    public ModelPurpose getPurpose() {
        return purpose;
    }

    /**
     * Reads the persisted profile before applying built-in defaults.
     *
     * @return saved defaults, if any
     */
    @JsonIgnore
    public ChatParams getDefaultChatParams() {
        return defaultChatParams;
    }

    /**
     * Associates a reusable generation profile with the registration.
     *
     * @param defaults reusable settings
     */
    public void setDefaultChatParams(final ChatParams defaults) {
        this.defaultChatParams = defaults;
    }

    /** @return the active summary profile, when applicable */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable SummaryParams getSummaryParams() {
        if (purpose != ModelPurpose.SUMMARY) {
            return null;
        }
        if (summaryProfiles.isEmpty()) {
            return SummaryParams.defaults();
        }
        return summaryProfiles.get(0);
    }

    /** @param profile replacement for the active profile, leaving other registrations unchanged */
    public void setSummaryParams(final SummaryParams profile) {
        setActive(summaryProfiles, profile);
    }

    /** @return linked summary profiles in priority order */
    @JsonIgnore
    public List<SummaryParams> getSummaryProfiles() {
        return summaryProfiles;
    }

    /** @return the active scene prompt profile, when applicable */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable ScenePromptParams getScenePromptParams() {
        if (purpose != ModelPurpose.SCENE_PROMPT) {
            return null;
        }
        if (scenePromptProfiles.isEmpty()) {
            return ScenePromptParams.defaults();
        }
        return scenePromptProfiles.get(0);
    }

    /** @param profile replacement for the active profile, leaving other registrations unchanged */
    public void setScenePromptParams(final ScenePromptParams profile) {
        setActive(scenePromptProfiles, profile);
    }

    /** @return linked scene prompt profiles in priority order */
    @JsonIgnore
    public List<ScenePromptParams> getScenePromptProfiles() {
        return scenePromptProfiles;
    }

    /** @return the active TTS profile, when applicable */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable TtsParams getTtsParams() {
        if (purpose.slotPurpose() != ModelPurpose.TTS) {
            return null;
        }
        if (ttsProfiles.isEmpty()) {
            return purpose.usesAudioProjector() ? TtsParams.projectedDefaults() : TtsParams.defaults();
        }
        return purpose.usesAudioProjector() ? ttsProfiles.get(0).withoutCodebookSettings() : ttsProfiles.get(0);
    }

    /** @param profile replacement for the active profile, leaving other registrations unchanged */
    public void setTtsParams(final TtsParams profile) {
        setActive(ttsProfiles, profile);
    }

    /** @return linked TTS profiles in priority order */
    @JsonIgnore
    public List<TtsParams> getTtsProfiles() {
        return ttsProfiles;
    }

    /** @return the active FLUX profile, when applicable */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable FluxParams getFluxParams() {
        if (purpose.fluxVersion() == 0) {
            return null;
        }
        if (fluxProfiles.isEmpty()) {
            return FluxParams.defaults(purpose);
        }
        return fluxProfiles.get(0);
    }

    /** @param profile replacement for the active profile, leaving other registrations unchanged */
    public void setFluxParams(final FluxParams profile) {
        setActive(fluxProfiles, profile);
    }

    /** @return linked FLUX profiles in priority order */
    @JsonIgnore
    public List<FluxParams> getFluxProfiles() {
        return fluxProfiles;
    }

    /** @return LoRA multiplier when this registration is an adapter */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable Float getAdapterWeight() {
        return purpose == ModelPurpose.FLUX_LORA ? (adapterWeight == null ? 1.0f : adapterWeight) : null;
    }

    /**
     * Copies all ordered profile links when saving or restoring a catalog.
     *
     * @param source registration whose purpose-specific settings should be copied
     */
    public void copyModelParams(final ModelEntry source) {
        replaceProfiles(summaryProfiles, source.getSummaryProfiles());
        replaceProfiles(scenePromptProfiles, source.getScenePromptProfiles());
        replaceProfiles(ttsProfiles, source.getTtsProfiles());
        replaceProfiles(fluxProfiles, source.getFluxProfiles());
        setAdapterWeight(source.getAdapterWeight());
    }

    /**
     * Apply only submitted settings. A patch to the label or file path must not
     * detach the active profile or discard the other links in the ordered list.
     *
     * @param edited validated registration
     * @param profileChanged whether the request edited the active profile
     */
    public void applyModelEdits(final ModelEntry edited, final boolean profileChanged) {
        setAdapterWeight(edited.getAdapterWeight());
        if (profileChanged) {
            switch (purpose.slotPurpose()) {
                case SUMMARY -> setSummaryParams(edited.getSummaryParams());
                case SCENE_PROMPT -> setScenePromptParams(edited.getScenePromptParams());
                case TTS -> setTtsParams(edited.getTtsParams());
                case FLUX -> setFluxParams(edited.getFluxParams());
                default -> throw new IllegalArgumentException("The model does not support these settings");
            }
        }
    }

    /** @param weight optional LoRA multiplier */
    private void setAdapterWeight(final Float weight) {
        if (weight != null && !Float.isFinite(weight)) {
            throw new IllegalArgumentException("LoRA weight must be finite");
        }
        adapterWeight = weight;
    }

    /**
     * Updates the highest priority link while retaining any alternative profiles.
     *
     * @param <T> profile type
     * @param profiles ordered links owned by this registration
     * @param profile active profile
     */
    private static <T> void setActive(final List<T> profiles, final T profile) {
        Objects.requireNonNull(profile, "An active profile is required");
        if (profiles.isEmpty()) {
            profiles.add(profile);
        } else {
            profiles.set(0, profile);
        }
    }

    /**
     * Copies links into a distinct managed list. The linked profiles are immutable.
     *
     * @param <T> profile type
     * @param target destination links
     * @param source original links
     */
    private static <T> void replaceProfiles(final List<T> target, final List<T> source) {
        if (target != source) {
            target.clear();
            target.addAll(source);
        }
    }

    /** @return this registration's recording, excluded from normal catalog responses */
    @JsonIgnore
    public @Nullable VoiceSample getVoiceSample() {
        return voiceSample;
    }

    /** @param sample replacement recording, or null to remove the current one */
    public void setVoiceSample(final @Nullable VoiceSample sample) {
        voiceSample = sample;
    }

    /**
     * Copies owned speech data when moving between working and saved registrations.
     * Ordinary parameter patches leave the recording and rules alone.
     *
     * @param source registration to copy
     */
    public void copySpeechData(final ModelEntry source) {
        final VoiceSample sample = source.getVoiceSample();
        voiceSample = sample == null ? null : sample.copy();
        setTtsDescriptionRules(source.getTtsDescriptionRules().stream().map(TtsDescriptionRule::new).toList());
    }

    /**
     * Reads the voice rules in first-match order.
     *
     * @return speech-description rules in evaluation order
     */
    @JsonIgnore
    public List<TtsDescriptionRule> getTtsDescriptionRules() {
        return ttsDescriptionRules;
    }

    /**
     * Replaces speech rules in place so JPA can remove orphaned entries.
     *
     * @param rules replacement speech-description rules in priority order
     */
    public void setTtsDescriptionRules(final List<TtsDescriptionRule> rules) {
        final List<TtsDescriptionRule> replacement = new ArrayList<>(rules);
        ttsDescriptionRules.clear();
        ttsDescriptionRules.addAll(replacement);
    }

    /**
     * Distinguishes saved model copies from working registrations.
     *
     * @return owning saved state or null for a working registration
     */
    @JsonIgnore
    public ChatState getSavedState() {
        return savedState;
    }

    /**
     * Records the state that owns this model copy.
     *
     * @param savedState owning saved state
     */
    public void setSavedState(final ChatState savedState) {
        this.savedState = savedState;
    }

    /**
     * Identifies the working registration that a copy came from.
     *
     * @return original working catalog ID
     */
    @JsonIgnore
    public Long getSourceModelId() {
        return sourceModelId;
    }

    /**
     * Preserves the original registration identity across restores.
     *
     * @param sourceModelId original working catalog ID
     */
    public void setSourceModelId(final Long sourceModelId) {
        this.sourceModelId = sourceModelId;
    }

    /**
     * Reads the saved position used when rebuilding the model picker.
     *
     * @return explicit catalog position, if assigned
     */
    @JsonIgnore
    public Integer getCatalogOrder() {
        return catalogOrder;
    }

    /**
     * Stores the position independently of the generated registration ID.
     *
     * @param catalogOrder explicit catalog position
     */
    public void setCatalogOrder(final Integer catalogOrder) {
        this.catalogOrder = catalogOrder;
    }
}
