package com.ememisya.llamacpp.domain;

import jakarta.persistence.CascadeType;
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

    /** The application uses one shared chat flow. */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "chat_flow_snapshot")
    @SequenceGenerator(name = "chat_flow_snapshot", sequenceName = "chat_flow_snapshot_seq",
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

    /** @return identifier of the shared chat flow */
    public Integer getId() {
        return id;
    }

    /** @param id chat flow identifier */
    public void setId(final Integer id) {
        this.id = id;
    }

    /** @return managed rules in the order in which they are evaluated */
    public List<ChatFlowRule> getRules() {
        return rules;
    }

    /** @param rules replacement rules in priority order */
    public void setRules(final List<ChatFlowRule> rules) {
        final List<ChatFlowRule> replacement = new ArrayList<>(rules);
        this.rules.clear();
        this.rules.addAll(replacement);
    }
}
