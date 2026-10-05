package com.ememisya.llamacpp.model;

import org.jspecify.annotations.Nullable;

/**
 * Selection used for chat requests without an explicit model.
 *
 * @param modelEntryId selected model, or null if the catalog is empty
 */
public record ModelSelection(@Nullable Long modelEntryId) {
}
