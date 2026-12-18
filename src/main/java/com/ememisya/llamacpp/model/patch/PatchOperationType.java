package com.ememisya.llamacpp.model.patch;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Supported JSON Patch operations. */
public enum PatchOperationType {
    /** Inserts a new member or array element. */
    ADD,
    /** Removes an existing value. */
    REMOVE,
    /** Changes an existing value. */
    REPLACE,
    /** Relocates an array element. */
    MOVE,
    /** Checks an existing value before proceeding. */
    TEST;

    /**
     * Uses the lowercase RFC 6902 spelling when serializing an operation.
     *
     * @return operation name on the wire
     */
    @JsonValue
    public String jsonName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
