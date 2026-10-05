package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ChatParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One reply's ordered speech inputs, with each distinct voice description sent once.
 *
 * @param modelEntryId registered Parler model
 * @param chatParams model generation parameters shared by all clips
 * @param speechModels optional companions kept loaded during synthesis
 * @param clips spoken text and conditioning in playback order
 * @param embeddings unique T5 embedding matrices used by the clips
 * @param playSteps decoder steps between codec chunks
 * @param stride overlap in PCM samples, or null for automatic overlap
 */
public record TtsStreamRequest(Long modelEntryId, ChatParams chatParams,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable SpeechModels speechModels,
        List<TtsStreamClip> clips, List<float[][]> embeddings,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer playSteps,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer stride) {

}
