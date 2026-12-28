package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.jni.EncoderContextLimitException;
import com.ememisya.llamacpp.jni.NativeMemoryException;
import java.util.concurrent.CancellationException;

/**
 * Preserves retry semantics without transferring native stack traces or arbitrary exceptions.
 * @param kind message category
 * @param message failure description
 * @param tokens actual prompt size
 * @param context configured context size
 * @param limit maximum context size
 */
record WorkerFailure(String kind, String message, int tokens, int context, int limit) {
    /** Convert a worker failure to a small typed reply. */
    static WorkerFailure describe(final Throwable error) {
        if (error instanceof EncoderContextLimitException context) {
            return new WorkerFailure("encoder", context.getMessage(), context.getPromptTokens(),
                    context.getContextSize(), context.getModelContextSize());
        }
        final String kind = error instanceof NativeMemoryException || error instanceof OutOfMemoryError ? "memory"
                : error instanceof IllegalArgumentException ? "invalid"
                : error instanceof CancellationException ? "cancel" : "native";
        return new WorkerFailure(kind, error.getMessage(), 0, 0, 0);
    }

    /** Recreate the exception expected by the inference and HTTP layers. */
    RuntimeException exception() {
        return switch (kind) {
            case "encoder" -> new EncoderContextLimitException(tokens, context, limit);
            case "memory" -> new NativeMemoryException(message);
            case "invalid" -> new IllegalArgumentException(message);
            case "cancel" -> new CancellationException(message);
            default -> new IllegalStateException(message);
        };
    }
}
