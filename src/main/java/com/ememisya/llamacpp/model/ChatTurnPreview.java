package com.ememisya.llamacpp.model;

import java.util.List;

/**
 * The currently generated text for an in-progress chat turn.
 *
 * @param text complete UTF-8 characters generated so far
 * @param complete whether text generation has finished
 * @param completedSpeechClips indices of successfully rendered stream clips
 */
public record ChatTurnPreview(String text, boolean complete, List<Integer> completedSpeechClips) {
}
