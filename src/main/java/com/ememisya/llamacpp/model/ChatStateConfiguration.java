package com.ememisya.llamacpp.model;

import java.util.List;

/**
 * Feature configuration captured with a saved chat state.
 *
 * @param featureSlots selected models for each feature
 * @param chatFlow ordered model routing rules
 */
public record ChatStateConfiguration(FeatureSlotsRequest featureSlots, List<ChatFlowRuleSettings> chatFlow) {
}
