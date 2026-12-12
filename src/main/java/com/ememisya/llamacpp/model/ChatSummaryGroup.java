package com.ememisya.llamacpp.model;

import java.util.List;

/**
 * Summary text and references to the original entries in the request or response transcript.
 *
 * @param content summary text
 * @param messageIndexes zero-based positions in the accompanying messages array
 */
public record ChatSummaryGroup(String content, List<Integer> messageIndexes) {
}
