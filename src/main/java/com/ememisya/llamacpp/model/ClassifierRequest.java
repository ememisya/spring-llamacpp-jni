package com.ememisya.llamacpp.model;

/**
 * Request payload for running a classifier over encoder output.
 */
public class ClassifierRequest {

    /** Token-by-dimension encoder output. */
    private float[][] embeddings;

    /**
     * Returns the token-by-dimension encoder output.
     *
     * @return embedding matrix, or {@code null} when omitted
     */
    public float[][] getEmbeddings() {
        return embeddings;
    }

    /**
     * Sets the token-by-dimension encoder output.
     *
     * @param embeddings encoder output matrix
     */
    public void setEmbeddings(final float[][] embeddings) {
        this.embeddings = embeddings;
    }
}
