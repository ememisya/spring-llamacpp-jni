package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.patch.Patchable;
import java.util.List;

/**
 * An ordered rule for a Parler model's speech description.
 *
 * @param description text to pass to T5
 * @param emotions ordered comparisons against GoEmotions scores
 */
public record TtsDescriptionRuleSettings(@Patchable String description,
        @Patchable List<ChatFlowEmotionConditionSettings> emotions) {
}
