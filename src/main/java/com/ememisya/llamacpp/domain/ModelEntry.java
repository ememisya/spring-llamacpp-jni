package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/** Catalog entry for a model file and its model-loading configuration. */
@Entity
@Table(name = "model_entry")
public class ModelEntry {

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
    @Embedded
    private SummaryParams summaryParams;

    /** Instructions available to scene prompt registrations. */
    @Embedded
    private ScenePromptParams scenePromptParams;

    /** Settings available to speech registrations. */
    @Embedded
    private TtsParams ttsParams;

    /** Output settings owned by the image transformer. */
    @Embedded
    private FluxParams fluxParams;

    /** Multiplier on the adapter's low-rank updates. */
    @Patchable
    private Float adapterWeight;

    /** Speech descriptions in priority order, including on snapshot copies. */
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "model_entry_id")
    @OrderColumn(name = "rule_order")
    private List<TtsDescriptionRule> ttsDescriptionRules = new ArrayList<>();

    /** Snapshot that owns this copy, or null for a working catalog entry. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "snapshot_state_id")
    private ChatState snapshotState;

    /** Original catalog identifier for a copy or a recreated registration. */
    private Long sourceModelId;

    /** Catalog position captured in a snapshot or restored to the working catalog. */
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
        this.purpose = purpose;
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

    /**
     * Resolves the summary profile, supplying defaults for a new summary model.
     *
     * @return summary settings when the model is registered for summaries
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable SummaryParams getSummaryParams() {
        return purpose != ModelPurpose.SUMMARY ? null : summaryParams == null ? SummaryParams.DEFAULTS : summaryParams;
    }

    /** @return Draw Scene instructions only for a scene prompt registration */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable ScenePromptParams getScenePromptParams() {
        return purpose != ModelPurpose.SCENE_PROMPT ? null : scenePromptParams == null ? ScenePromptParams.DEFAULTS : scenePromptParams;
    }

    /**
     * Resolves the speech profile, supplying defaults for a new Parler model.
     *
     * @return speech settings when the model is registered for TTS
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable TtsParams getTtsParams() {
        return purpose != ModelPurpose.TTS ? null : ttsParams == null ? TtsParams.DEFAULTS : ttsParams;
    }

    /** @return image settings for a FLUX transformer, or null for other registrations */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable FluxParams getFluxParams() {
        return purpose.fluxVersion() == 0 ? null : fluxParams == null ? FluxParams.defaults(purpose) : fluxParams;
    }

    /** @return LoRA multiplier when this registration is an adapter */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable Float getAdapterWeight() {
        return purpose == ModelPurpose.FLUX_LORA ? (adapterWeight == null ? 1.0f : adapterWeight) : null;
    }

    /**
     * Copies the settings specific to the source model's role.
     *
     * @param source registration whose purpose-specific settings should be copied
     */
    public void copyModelParams(final ModelEntry source) {
        summaryParams = source.getSummaryParams();
        scenePromptParams = source.getScenePromptParams();
        ttsParams = source.getTtsParams();
        fluxParams = source.getFluxParams();
        adapterWeight = source.getAdapterWeight();
        if (adapterWeight != null && !Float.isFinite(adapterWeight)) {
            throw new IllegalArgumentException("LoRA weight must be finite");
        }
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
     * @return owning snapshot or null for a working registration
     */
    @JsonIgnore
    public ChatState getSnapshotState() {
        return snapshotState;
    }

    /**
     * Records the state that owns this model copy.
     *
     * @param snapshotState owning snapshot
     */
    public void setSnapshotState(final ChatState snapshotState) {
        this.snapshotState = snapshotState;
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
