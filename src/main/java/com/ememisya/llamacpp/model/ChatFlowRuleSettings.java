package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.patch.Patchable;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A rule in the ordered chat flow.
 *
 * @param id existing rule ID, or null for a new rule
 * @param previousModels eligible models that could have generated the reply
 * @param emotions ordered comparisons against GoEmotions scores
 * @param targetModelId chat model to use for the next turn
 */
public record ChatFlowRuleSettings(@Nullable Long id, @Patchable List<Long> previousModels,
        @Patchable List<ChatFlowEmotionConditionSettings> emotions, @Patchable @Nullable Long targetModelId) {

}
