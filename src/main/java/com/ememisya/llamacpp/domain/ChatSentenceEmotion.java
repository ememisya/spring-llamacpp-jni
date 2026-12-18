package com.ememisya.llamacpp.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import java.util.LinkedHashMap;
import java.util.Map;
import org.hibernate.annotations.BatchSize;

/** GoEmotion scores for a sentence in a saved assistant message. */
@Entity
@Table(name = "chat_sentence_emotion")
public class ChatSentenceEmotion {

    /** Internal database identifier. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** UTF-16 offset where the sentence starts. */
    @Column(name = "sentence_start", nullable = false)
    private int start;

    /** Exclusive UTF-16 offset where the sentence ends. */
    @Column(name = "sentence_end", nullable = false)
    private int end;

    /** Classifier scores by emotion category. */
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "chat_sentence_emotion_score", joinColumns = @JoinColumn(name = "sentence_id"))
    @MapKeyColumn(name = "category", length = 32)
    @Column(name = "score", nullable = false)
    private Map<String, Double> scores = new LinkedHashMap<>();

    /** Default constructor used by JPA and Jackson. */
    public ChatSentenceEmotion() {
    }

    /**
     * Copies the sentence range and scores for a saved transcript.
     *
     * @param source sentence scores to copy into a saved message
     */
    public ChatSentenceEmotion(final ChatSentenceEmotion source) {
        start = source.start;
        end = source.end;
        scores.putAll(source.scores);
    }

    /**
     * Locates the first character covered by this classification.
     *
     * @return first offset of the sentence
     */
    public int getStart() {
        return start;
    }

    /**
     * Marks the beginning of the classified text.
     *
     * @param start first offset of the sentence
     */
    public void setStart(final int start) {
        this.start = start;
    }

    /**
     * Locates the first character beyond the classified range.
     *
     * @return exclusive end of the sentence
     */
    public int getEnd() {
        return end;
    }

    /**
     * Marks the end of the half-open sentence range.
     *
     * @param end exclusive end of the sentence
     */
    public void setEnd(final int end) {
        this.end = end;
    }

    /**
     * Reads the classifier output for this sentence.
     *
     * @return classifier scores by emotion category
     */
    public Map<String, Double> getScores() {
        return scores;
    }

    /**
     * Copies the new values into the existing persistence collection.
     *
     * @param scores replacement classifier scores
     */
    public void setScores(final Map<String, Double> scores) {
        final Map<String, Double> replacement = scores == null ? Map.of() : new LinkedHashMap<>(scores);
        this.scores.clear();
        this.scores.putAll(replacement);
    }
}
