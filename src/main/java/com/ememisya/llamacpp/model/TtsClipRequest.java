package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.TtsParams;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

/** Speech clip prompt and its speech generation settings. */
public class TtsClipRequest extends ChatRequest {

    /** Request-specific speech settings. */
    private TtsParams ttsParams = TtsParams.defaults();

    /**
     * Resolves the speech options used for this individual speech request.
     *
     * @return speech settings for this clip
     */
    public TtsParams getTtsParams() {
        return ttsParams;
    }

    /**
     * Applies supplied values while keeping defaults for an omitted profile.
     *
     * @param ttsParams clip-specific settings
     */
    @JsonSetter(nulls = Nulls.SKIP)
    public void setTtsParams(final TtsParams ttsParams) {
        this.ttsParams = ttsParams;
    }
}
