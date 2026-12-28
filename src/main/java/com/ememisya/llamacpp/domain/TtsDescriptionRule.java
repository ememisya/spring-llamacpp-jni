package com.ememisya.llamacpp.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

/** A Parler speech description selected by ordered emotion conditions. */
@Entity
@Table(name = "tts_description_rule")
public class TtsDescriptionRule {

    /** Identity of this rule in the working catalog or a saved state. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Speech description sent to T5 when this rule matches. */
    @Lob
    @Column(nullable = false)
    private String description;

    /** Emotion conditions in expression order. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "tts_description_rule_emotions", joinColumns = @JoinColumn(name = "rule_id"),
            inverseJoinColumns = @JoinColumn(name = "condition_id"))
    @OrderColumn(name = "condition_order")
    private List<ChatFlowEmotionCondition> emotions = new ArrayList<>();

    /** Constructor for JPA. */
    protected TtsDescriptionRule() {
    }

    /**
     * Associates voice conditioning text with an ordered emotion expression.
     *
     * @param description speech description
     * @param emotions ordered classifier conditions
     */
    public TtsDescriptionRule(final String description, final List<ChatFlowEmotionCondition> emotions) {
        this.description = description;
        this.emotions.addAll(emotions);
    }

    /**
     * Copies the expression into a rule with an independent database identity.
     *
     * @param source rule to copy into a different catalog or saved state
     */
    public TtsDescriptionRule(final TtsDescriptionRule source) {
        this(source.getDescription(), source.getEmotions());
    }

    /**
     * Reads the conditioning text sent to T5 when the rule matches.
     *
     * @return speech description
     */
    public String getDescription() {
        return description;
    }

    /**
     * Reads the comparisons used to select this voice description.
     *
     * @return ordered emotion conditions
     */
    public List<ChatFlowEmotionCondition> getEmotions() {
        return emotions;
    }

}
