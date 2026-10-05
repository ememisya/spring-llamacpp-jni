package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;

/** Catalog entry for a GGUF file and its model-loading configuration. */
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

    /** GGUF path on the application host. */
    @Column(nullable = false, length = 4096)
    @Patchable
    private String path;

    /** Number of layers to offload. */
    @Column(nullable = false)
    @Patchable
    private int gpuLayers;

    /** Feature this model serves. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Patchable
    @NotNull
    private ModelPurpose purpose;

    /** Optional reusable generation settings. */
    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private ChatParams defaultChatParams;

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

    /** @return stable model ID */
    public Long getId() {
        return id;
    }

    /** @return display label */
    public String getLabel() {
        return label;
    }

    /** @return path on the application host */
    public String getPath() {
        return path;
    }

    /** @return offloaded layer count */
    public int getGpuLayers() {
        return gpuLayers;
    }

    /** @return application feature */
    public ModelPurpose getPurpose() {
        return purpose;
    }

    /** @return saved defaults, if any */
    @JsonIgnore
    public ChatParams getDefaultChatParams() {
        return defaultChatParams;
    }

    /** @param defaults reusable settings */
    public void setDefaultChatParams(final ChatParams defaults) {
        this.defaultChatParams = defaults;
    }

    /** @return speech-description rules in evaluation order */
    @JsonIgnore
    public List<TtsDescriptionRule> getTtsDescriptionRules() {
        return ttsDescriptionRules;
    }

    /** @param rules replacement speech-description rules in priority order */
    public void setTtsDescriptionRules(final List<TtsDescriptionRule> rules) {
        final List<TtsDescriptionRule> replacement = new ArrayList<>(rules);
        ttsDescriptionRules.clear();
        ttsDescriptionRules.addAll(replacement);
    }

    /** @return owning snapshot or null for a working registration */
    @JsonIgnore
    public ChatState getSnapshotState() {
        return snapshotState;
    }

    /** @param snapshotState owning snapshot */
    public void setSnapshotState(final ChatState snapshotState) {
        this.snapshotState = snapshotState;
    }

    /** @return original working catalog ID */
    @JsonIgnore
    public Long getSourceModelId() {
        return sourceModelId;
    }

    /** @param sourceModelId original working catalog ID */
    public void setSourceModelId(final Long sourceModelId) {
        this.sourceModelId = sourceModelId;
    }

    /** @return explicit catalog position, if assigned */
    @JsonIgnore
    public Integer getCatalogOrder() {
        return catalogOrder;
    }

    /** @param catalogOrder explicit catalog position */
    public void setCatalogOrder(final Integer catalogOrder) {
        this.catalogOrder = catalogOrder;
    }
}
