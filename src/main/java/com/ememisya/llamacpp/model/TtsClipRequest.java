package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.TtsParams;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

/** Speech clip prompt and its Parler-specific settings. */
public class TtsClipRequest extends ChatRequest {

    /** Request-specific speech settings. */
    private TtsParams ttsParams = TtsParams.DEFAULTS;

    /** @return speech settings for this clip */
    public TtsParams getTtsParams() {
        return ttsParams;
    }

    /** @param ttsParams clip-specific settings */
    @JsonSetter(nulls = Nulls.SKIP)
    public void setTtsParams(final TtsParams ttsParams) {
        this.ttsParams = ttsParams;
    }
}
