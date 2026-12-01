package com.ememisya.llamacpp.domain;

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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** Catalog entry for a GGUF file and its model-loading configuration. */
@Entity
@Table(name = "model_entry")
public class ModelEntry {

    /** Application features that can use a registered model. */
    public enum Purpose {
        /** Text generation. */
        CHAT,
        /** GoEmotions encoder. */
        BERT_ENCODER,
        /** Speech description encoder. */
        T5_ENCODER,
        /** Parler speech decoder. */
        TTS
    }

    /** Stable model identifier. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Display label. */
    @Column(nullable = false)
    private String label;

    /** GGUF path on the application host. */
    @Column(nullable = false, length = 4096)
    private String path;

    /** Number of layers to offload. */
    @Column(nullable = false)
    private int gpuLayers;

    /** Feature this model serves. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Purpose purpose;

    /** Optional reusable generation settings. */
    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private ChatParams defaultChatParams;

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
            final Purpose purpose) {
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
            final Purpose purpose) {
        setLabel(label);
        setPath(path);
        setGpuLayers(gpuLayers);
        setPurpose(purpose);
    }

    /** @return stable model ID */
    public Long getId() {
        return id;
    }

    /** @param id model identifier */
    public void setId(final Long id) {
        this.id = id;
    }

    /** @return display label */
    public String getLabel() {
        return label;
    }

    /** @param label display label */
    public void setLabel(final String label) {
        this.label = label;
    }

    /** @return path on the application host */
    public String getPath() {
        return path;
    }

    /** @param path path on the application host */
    public void setPath(final String path) {
        this.path = path;
    }

    /** @return offloaded layer count */
    public int getGpuLayers() {
        return gpuLayers;
    }

    /** @param gpuLayers offloaded layer count */
    public void setGpuLayers(final int gpuLayers) {
        this.gpuLayers = gpuLayers;
    }

    /** @return application feature */
    public Purpose getPurpose() {
        return purpose;
    }

    /** @param purpose application feature */
    public void setPurpose(final Purpose purpose) {
        this.purpose = purpose;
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
