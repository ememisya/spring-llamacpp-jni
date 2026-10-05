package com.ememisya.llamacpp.jni;

/** A recoverable allocation failure reported by native inference. */
public class NativeMemoryException extends IllegalStateException {

    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** @param message native allocation failure */
    public NativeMemoryException(final String message) {
        super(message);
    }
}
