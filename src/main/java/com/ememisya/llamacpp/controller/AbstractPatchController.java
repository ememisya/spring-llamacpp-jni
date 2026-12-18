package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.patch.OrderedRules;
import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.ememisya.llamacpp.model.patch.PatchOperationType;
import com.ememisya.llamacpp.patch.Patchable;
import com.ememisya.llamacpp.service.LlamaCppService;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.flipkart.zjsonpatch.CompatibilityFlags;
import com.flipkart.zjsonpatch.JsonPatch;
import com.flipkart.zjsonpatch.JsonPatchApplicationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Applies annotated JSON Patch changes to a detached, validated resource. */
public abstract class AbstractPatchController extends AbstractApplicationController {

    /** RFC 6901 array indices, including the append position. */
    private static final Pattern ARRAY_INDEX = Pattern.compile("0|[1-9][0-9]*|-");

    /** Application JSON mapper used to preserve the HTTP property names. */
    private final ObjectMapper json;

    /** Validates the complete resource after all operations apply. */
    private final Validator validator;

    /**
     * Creates a patch resource that needs only JSON mapping and validation.
     *
     * @param json application JSON mapper
     * @param validator bean validator
     */
    protected AbstractPatchController(final ObjectMapper json, final Validator validator) {
        this(json, validator, Optional.empty());
    }

    /**
     * Supports patch resources that also expose native operations.
     *
     * @param json application JSON mapper
     * @param validator bean validator
     * @param llama configured inference backend
     */
    protected AbstractPatchController(final ObjectMapper json, final Validator validator,
            final Optional<LlamaCppService> llama) {
        super(llama);
        this.json = json;
        this.validator = validator;
    }

    /**
     * Applies changes to a resource with a concrete Java class.
     *
     * @param <T> resource type
     * @param operations submitted operations in order
     * @param current current resource
     * @param type resource class
     * @return patched resource, or the original for a read-only patch
     */
    protected final <T> T applyPatches(final List<PatchOperation> operations, final T current, final Class<T> type) {
        return applyPatches(operations, current, json.constructType(type));
    }

    /**
     * Preserves the rule element type when patching an ordered list.
     *
     * @param <T> rule type
     * @param operations submitted operations
     * @param current current ordered rules
     * @param ruleType type of each rule
     * @return patched rules
     */
    protected final <T> List<T> applyRulePatches(final List<PatchOperation> operations, final List<T> current,
            final Class<T> ruleType) {
        final JavaType type = json.getTypeFactory().constructParametricType(OrderedRules.class, ruleType);
        final OrderedRules<T> patched = applyPatches(operations, new OrderedRules<>(current), type);
        return patched.rules();
    }

    /**
     * Applies the document in order to a detached copy of the resource.
     *
     * @param <T> resource type
     * @param operations submitted operations
     * @param current current resource
     * @param type JSON resource type
     * @return validated result
     */
    private <T> T applyPatches(final List<PatchOperation> operations, final T current, final JavaType type) {
        try {
            final JsonNode patched = json.valueToTree(current);
            for (final PatchOperation operation : operations) {
                applyOperation(operation, type, patched);
            }
            // Preserve identity for test-only documents so the service can skip persistence.
            return operations.stream().allMatch(operation -> operation.op() == PatchOperationType.TEST)
                    ? current : readResource(patched, type);
        } catch (final JsonPatchApplicationException | IOException error) {
            throw new IllegalArgumentException(error.getMessage(), error);
        }
    }

    /**
     * Applies one authorized operation against the result of the preceding operations.
     *
     * @param operation requested change
     * @param type root resource type
     * @param patched detached document
     */
    private void applyOperation(final PatchOperation operation, final JavaType type, final JsonNode patched) {
        authorize(operation, type);
        if (operation.op() == PatchOperationType.TEST) {
            test(patched.at(PatchOperation.pointer(operation.path())), operation.value());
            return;
        }
        JsonPatch.applyInPlace(json.valueToTree(List.of(operation)), patched,
                EnumSet.of(CompatibilityFlags.FORBID_REMOVE_MISSING_OBJECT));
    }

    /**
     * Builds a validated resource without coercing invalid numeric or null values.
     *
     * @param <T> resource type
     * @param patched completed document
     * @param type root resource type
     * @return validated resource
     * @throws IOException if the document cannot be read as the resource type
     */
    private <T> T readResource(final JsonNode patched, final JavaType type) throws IOException {
        final T result = json.readerFor(type)
                .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .readValue(patched);
        validator.validate(result).stream().findFirst().ifPresent(AbstractPatchController::invalid);
        return result;
    }

    /**
     * Compares numeric values by magnitude so equivalent JSON numbers pass the same test.
     *
     * @param actual value at the pointer
     * @param expected submitted value
     */
    private static void test(final JsonNode actual, final JsonNode expected) {
        if (!actual.equals((left, right) -> {
            if (left.isNumber() && right.isNumber()) {
                return new BigDecimal(left.asText()).compareTo(new BigDecimal(right.asText()));
            }
            return left.equals(right) ? 0 : 1;
        }, expected)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The settings changed. Reopen the editor and try again.");
        }
    }

    /**
     * Checks write permissions on both ends of a move and on newly supplied values.
     *
     * @param operation requested operation
     * @param type resource type
     */
    private void authorize(final PatchOperation operation, final JavaType type) {
        if (operation == null) {
            throw new IllegalArgumentException("Each patch operation must be an object");
        }
        if (operation.op() == PatchOperationType.TEST) {
            return;
        }
        final JavaType target = writableType(type, operation.path(), operation.op());
        if (operation.op() == PatchOperationType.MOVE) {
            writableType(type, operation.from(), PatchOperationType.MOVE);
        } else if (operation.op() != PatchOperationType.REMOVE) {
            checkValue(target, operation.value());
        }
    }

    /**
     * Walks a pointer using the permissions on its final property or array element.
     *
     * @param type root resource type
     * @param path operation pointer
     * @param operation requested operation
     * @return type of the writable destination
     */
    private JavaType writableType(final JavaType type, final String path, final PatchOperationType operation) {
        JavaType target = type;
        Patchable property = null;
        PatchOperationType[] allowed = {};
        for (JsonPointer pointer = PatchOperation.pointer(path); !pointer.matches(); pointer = pointer.tail()) {
            final String name = pointer.getMatchingProperty();
            if (target.isCollectionLikeType()) {
                target = elementType(target, name);
                allowed = property == null ? new PatchOperationType[0] : property.elements();
                property = null;
            } else {
                final BeanPropertyDefinition field = property(target, name);
                property = annotation(field);
                target = field.getPrimaryType();
                allowed = property == null ? new PatchOperationType[0] : property.ops();
            }
        }
        requireAllowed(operation, path, allowed);
        return target;
    }

    /**
     * Enforces the operations declared for the final pointer segment.
     *
     * @param operation requested change
     * @param path full pointer for diagnostics
     * @param allowed operations permitted at this location
     */
    private static void requireAllowed(final PatchOperationType operation, final String path,
            final PatchOperationType[] allowed) {
        if (!Arrays.asList(allowed).contains(operation)) {
            throw new IllegalArgumentException(operation.jsonName() + " is not allowed at " + path);
        }
    }

    /**
     * Resolves the element type after validating a collection pointer segment.
     *
     * @param collection current collection type
     * @param index pointer segment
     * @return type of one element
     */
    private static JavaType elementType(final JavaType collection, final String index) {
        if (!ARRAY_INDEX.matcher(index).matches()) {
            throw new IllegalArgumentException("Invalid JSON Patch array index: " + index);
        }
        return collection.getContentType();
    }

    /**
     * Rejects nested read-only fields supplied through a writable parent.
     *
     * @param type expected value type
     * @param value supplied value, checked recursively for read-only members
     */
    private void checkValue(final JavaType type, final JsonNode value) {
        if (value.isArray() && type.isCollectionLikeType()) {
            value.forEach(item -> checkValue(type.getContentType(), item));
        } else if (value.isObject()) {
            for (final var member : value.properties()) {
                final BeanPropertyDefinition field = property(type, member.getKey());
                if (annotation(field) == null) {
                    throw new IllegalArgumentException("Property is read-only: " + member.getKey());
                }
                checkValue(field.getPrimaryType(), member.getValue());
            }
        }
    }

    /**
     * Resolves a JSON name using the same property definitions as request deserialization.
     *
     * @param type bean type
     * @param name JSON property name
     * @return property exposed on the resource
     */
    private BeanPropertyDefinition property(final JavaType type, final String name) {
        return json.getDeserializationConfig().introspect(type).findProperties().stream()
                .filter(property -> property.getName().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown patch property: " + name));
    }

    /**
     * Locates patch permissions using setter, field and accessor precedence.
     *
     * @param property JSON property
     * @return patch declaration from its setter, field, or record accessor
     */
    private static Patchable annotation(final BeanPropertyDefinition property) {
        for (final var member : Arrays.asList(property.getSetter(), property.getField(), property.getGetter())) {
            if (member != null && member.hasAnnotation(Patchable.class)) {
                return member.getAnnotation(Patchable.class);
            }
        }
        return null;
    }

    /**
     * Reports the failing property alongside its validation message.
     *
     * @param violation failed validation of the patched resource
     */
    private static void invalid(final ConstraintViolation<?> violation) {
        throw new IllegalArgumentException(violation.getPropertyPath() + " " + violation.getMessage());
    }
}
