package com.ememisya.llamacpp.model.patch;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.regex.Pattern;

/**
 * One operation from an RFC 6902 patch document.
 *
 * @param op requested operation
 * @param path destination JSON Pointer
 * @param value supplied value, including explicit JSON null
 * @param from source JSON Pointer for a move
 */
public record PatchOperation(PatchOperationType op, String path,
        @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode value,
        @JsonInclude(JsonInclude.Include.NON_NULL) String from) {

    /** Media type registered for JSON Patch documents. */
    public static final String MEDIA_TYPE = "application/json-patch+json";

    /** Finds invalid RFC 6901 escape sequences. */
    private static final Pattern INVALID_ESCAPE = Pattern.compile("~(?![01])");

    /**
     * Reads the operation without coercing pointers or treating a missing value as JSON null.
     *
     * @param object JSON operation object
     * @return validated operation
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static PatchOperation read(final JsonNode object) {
        final PatchOperationType op = operationType(requiredText(object, "op"));
        final String path = requiredText(object, "path");
        pointer(path);
        final JsonNode value = object.get("value");
        if ((op == PatchOperationType.ADD || op == PatchOperationType.REPLACE || op == PatchOperationType.TEST) && value == null) {
            throw new IllegalArgumentException("Patch operation requires a value");
        }
        final String from = op == PatchOperationType.MOVE ? requiredText(object, "from") : null;
        if (from != null) {
            pointer(from);
        }
        return new PatchOperation(op, path, value, from);
    }

    /**
     * Resolves only the supported lowercase RFC operation names.
     *
     * @param name operation as sent by the client
     * @return corresponding patch operation type
     */
    private static PatchOperationType operationType(final String name) {
        return switch (name) {
            case "add" -> PatchOperationType.ADD;
            case "remove" -> PatchOperationType.REMOVE;
            case "replace" -> PatchOperationType.REPLACE;
            case "move" -> PatchOperationType.MOVE;
            case "test" -> PatchOperationType.TEST;
            default -> throw new IllegalArgumentException("Unsupported patch operation: " + name);
        };
    }

    /**
     * Rejects malformed escapes before compiling an RFC 6901 pointer.
     *
     * @param path RFC 6901 pointer text
     * @return compiled pointer
     */
    public static JsonPointer pointer(final String path) {
        if (INVALID_ESCAPE.matcher(path).find()) {
            throw new IllegalArgumentException("Invalid JSON Pointer escape: " + path);
        }
        return JsonPointer.compile(path);
    }

    /**
     * Reads a required string without coercing numbers or nulls.
     *
     * @param object operation object
     * @param member required member
     * @return the member's string value
     */
    private static String requiredText(final JsonNode object, final String member) {
        final JsonNode value = object.path(member);
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Patch operation requires a string " + member);
        }
        return value.textValue();
    }
}
