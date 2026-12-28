package com.ememisya.llamacpp.model;

import org.jspecify.annotations.Nullable;

/** @param name new saved state name or null to clear it */
public record ChatStateName(@Nullable String name) {
}
