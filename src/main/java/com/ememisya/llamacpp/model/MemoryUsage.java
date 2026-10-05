package com.ememisya.llamacpp.model;

import org.jspecify.annotations.Nullable;

/**
 * Resident RAM used by the backend process.
 * @param usedBytes memory in bytes, or null if unavailable
 */
public record MemoryUsage(@Nullable Long usedBytes) {
}
