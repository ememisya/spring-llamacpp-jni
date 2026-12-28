package com.ememisya.llamacpp.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

/** The shared, ordered list of chat model switching rules. */
@Entity
@Table(name = "chat_flow")
public class ChatFlow {
    /** Only working rows have an owner. Saved copies are shared across workspaces. */
    @Column(length = 160, updatable = false, unique = true)
    private String workspace;

    /**
     * Assigns this new working row to the current catalog.
     * @param owner normalized working catalog identifier
     * @return the new working row
     */
    public ChatFlow forWorkspace(final String owner) {
        workspace = owner;
        return this;
    }


    /** Generated key for a working or saved flow. */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "chat_flow_saved_state")
    @SequenceGenerator(name = "chat_flow_saved_state", sequenceName = "chat_flow_snapshot_seq",
            initialValue = 2, allocationSize = 1)
    private Integer id;

    /** Rules ordered by priority. */
    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "flow_id")
    @OrderColumn(name = "rule_order")
    private List<ChatFlowRule> rules = new ArrayList<>();

    /** Constructor for JPA. */
    public ChatFlow() {
    }

    /**
     * Exposes the live rule list used for first-match routing.
     *
     * @return managed rules in the order in which they are evaluated
     */
    public List<ChatFlowRule> getRules() {
        return rules;
    }

    /**
     * Replaces rule priorities in place so JPA can track deletions.
     *
     * @param rules replacement rules in priority order
     */
    public void setRules(final List<ChatFlowRule> rules) {
        final List<ChatFlowRule> replacement = new ArrayList<>(rules);
        this.rules.clear();
        this.rules.addAll(replacement);
    }
}
