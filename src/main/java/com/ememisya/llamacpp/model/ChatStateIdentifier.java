package com.ememisya.llamacpp.model;

import java.time.LocalDateTime;
import org.jspecify.annotations.Nullable;

/**
 * Projection representing a persisted chat state.
 */
public interface ChatStateIdentifier {

    /**
     * Returns the identifier.
     *
     * @return identifier
     */
    Long getId();

    /**
     * Returns the timestamp associated with the state.
     *
     * @return state timestamp
     */
    LocalDateTime getTimestamp();

    /** @return name chosen at save time or later */
    @Nullable String getName();

    /** @return number of saved model registrations */
    int getModelCount();

    /** @return label of the active chat registration, if assigned */
    @Nullable String getChatModelLabel();

    /** @return label of the selected speech registration, if assigned */
    @Nullable String getSpeechModelLabel();
}
