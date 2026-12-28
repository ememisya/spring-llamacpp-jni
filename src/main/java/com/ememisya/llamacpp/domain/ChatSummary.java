package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** An editable summary and the original messages it represents in a saved state. */
@Entity
@Table(name = "chat_summary")
public class ChatSummary {

    /** Identifier owned by the saved state. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Text used in subsequent inference prompts. */
    @Lob
    @Column(nullable = false)
    private String content;

    /** Absent for manually created summaries and older saved states. */
    @ManyToMany(cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @JoinTable(name = "chat_summary_details", joinColumns = @JoinColumn(name = "summary_id"),
            inverseJoinColumns = @JoinColumn(name = "details_id"))
    @OrderColumn(name = "details_order")
    private List<SummaryDetails> details = new ArrayList<>();

    /** References the original transcript entries without owning them. */
    @OneToMany
    @JoinTable(name = "chat_summary_messages", joinColumns = @JoinColumn(name = "summary_id"),
            inverseJoinColumns = @JoinColumn(name = "message_id"))
    private List<ChatMessage> messages = new ArrayList<>();

    /** Constructor for JPA. */
    protected ChatSummary() {
    }

    /**
     * Associates summary text with the original transcript entries it covers.
     *
     * @param content generated or edited summary
     * @param messages messages belonging to this group
     * @param details model and context captured at generation time
     */
    public ChatSummary(final String content, final List<ChatMessage> messages, final @Nullable SummaryDetails details) {
        this.content = content;
        this.messages.addAll(messages);
        if (details != null) {
            this.details.add(details);
        }
    }

    /** @return the recorded generation details, if available */
    public @Nullable SummaryDetails getDetails() {
        return details.isEmpty() ? null : details.get(0);
    }

    /** @return generation records in priority order */
    @JsonIgnore
    public List<SummaryDetails> getGenerationDetails() {
        return details;
    }

    /**
     * Reads the text used in place of the summarized messages.
     *
     * @return stored summary text
     */
    public String getContent() {
        return content;
    }

    /**
     * Lists the source transcript entries for editing or expanding the summary.
     *
     * @return original messages covered by this summary
     */
    public List<ChatMessage> getMessages() {
        return messages;
    }
}
