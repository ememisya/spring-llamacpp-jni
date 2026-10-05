package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.patch.Patchable;
import org.jspecify.annotations.Nullable;

/**
 * Tests a single GoEmotions classifier score.
 *
 * @param category GoEmotions label
 * @param operator score comparison
 * @param threshold percentage from zero through one hundred
 * @param join operator connecting to the preceding emotion condition
 */
public record ChatFlowEmotionConditionSettings(
        @Patchable @Nullable String category,
        @Patchable ChatFlowComparison operator,
        @Patchable @Nullable Double threshold,
        @Patchable ChatFlowJoin join) {
}
