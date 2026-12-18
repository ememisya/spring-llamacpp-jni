package com.ememisya.llamacpp.controller;

import com.ememisya.llamacpp.model.patch.PatchOperation;
import com.ememisya.llamacpp.patch.Patchable;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static com.ememisya.llamacpp.model.patch.PatchOperationType.ADD;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.MOVE;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.REMOVE;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.REPLACE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks the JSON Patch rules shared by the settings controllers. */
class AbstractPatchControllerTest {

    /** Bean validation provider used by the fixture controller. */
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();

    /** Mapper used by the controller and HTTP arguments. */
    private final ObjectMapper json = new ObjectMapper();

    /** Inherits the patch operation in the same way as the HTTP controllers. */
    private final AbstractPatchController controller = new AbstractPatchController(json, VALIDATION.getValidator()) { };

    /** Current resource with both writable and read-only members. */
    private final Profile current = new Profile(2L, 10.0, 1, null, List.of("original"));

    /** Releases the validator provider. */
    @AfterAll
    static void closeValidator() {
        VALIDATION.close();
    }

    /** @param body rejected patch document */
    @ParameterizedTest
    @ValueSource(strings = {
        "{}",
        "[null]",
        "[{\"path\":\"/count\",\"value\":2}]",
        "[{\"op\":\"REPLACE\",\"path\":\"/count\",\"value\":2}]",
        "[{\"op\":\"replace\",\"path\":6,\"value\":2}]",
        "[{\"op\":\"replace\",\"path\":\"count\",\"value\":2}]",
        "[{\"op\":\"replace\",\"path\":\"/a~9b\",\"value\":2}]",
        "[{\"op\":\"replace\",\"path\":\"/count\"}]",
        "[{\"op\":\"move\",\"path\":\"/names/0\"}]",
        "[{\"op\":\"move\",\"path\":\"/names/0\",\"from\":\"/count\"}]",
        "[{\"op\":\"replace\",\"path\":\"/unknown\",\"value\":2}]",
        "[{\"op\":\"replace\",\"path\":\"/id\",\"value\":4}]",
        "[{\"op\":\"replace\",\"path\":\"\",\"value\":{}}]",
        "[{\"op\":\"replace\",\"path\":\"/a~1b~0\",\"value\":\"missing\"}]",
        "[{\"op\":\"replace\",\"path\":\"/count\",\"value\":0}]",
        "[{\"op\":\"replace\",\"path\":\"/count\",\"value\":null}]",
        "[{\"op\":\"replace\",\"path\":\"/count\",\"value\":1.5}]",
        "[{\"op\":\"add\",\"path\":\"/names/01\",\"value\":\"out of bounds\"}]",
        "[{\"op\":\"add\",\"path\":\"/names/3\",\"value\":\"out of bounds\"}]",
        "[{\"op\":\"remove\",\"path\":\"/a~1b~0\"}]",
        "[{\"op\":\"add\",\"path\":\"/names/-\",\"value\":{\"id\":7}}]"
    })
    void rejectsInvalidOperations(final String body) {
        assertThrows(Exception.class, () -> apply(body));
    }

    /** @throws Exception if the operation document cannot be read */
    @Test
    void appliesOperationsInOrderAndDecodesEscapedPropertyNames() throws Exception {
        final Profile changed = apply("""
                [{"op":"test","path":"/id","value":2},
                 {"op":"test","path":"/scale","value":10},
                 {"op":"add","path":"/a~1b~0","value":"note"},
                 {"op":"test","path":"/a~1b~0","value":"note"},
                 {"op":"remove","path":"/a~1b~0"},
                 {"op":"add","path":"/names/-","value":"extra"},
                 {"op":"move","from":"/names/1","path":"/names/0"},
                 {"op":"remove","path":"/names/1"},
                 {"op":"replace","path":"/count","value":3}]
                """);
        assertEquals(new Profile(2L, 10, 3, null, List.of("extra")), changed);
        assertEquals(List.of("original"), current.names());
    }

    /** @throws Exception if the operation document cannot be read */
    @Test
    void leavesTestOnlyAndEmptyPatchesUnchanged() throws Exception {
        assertSame(current, apply("[]"));
        assertSame(current, apply("""
                [{"op":"test","path":"/names/0","value":"original"}]
                """));
    }

    /** An earlier edit never reaches the managed resource when a later guard fails. */
    @Test
    void rejectsStaleTestsAtomically() {
        final var failure = assertThrows(ResponseStatusException.class, () -> apply("""
                [{"op":"replace","path":"/count","value":4},
                 {"op":"test","path":"/scale","value":"10.0"}]
                """));
        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        assertEquals(1, current.count());
    }

    /** Rejects attempts to assign IDs within an inserted rule. */
    @Test
    void protectsNestedRuleIdentifiers() {
        final List<Rule> rules = List.of(new Rule(1L, "old"));
        assertThrows(IllegalArgumentException.class, () -> controller.applyRulePatches(read("""
                [{"op":"add","path":"/rules/-","value":{"id":25,"description":"new"}}]
                """), rules, Rule.class));
    }

    /** @param body JSON Patch document
     * @return patched fixture
     * @throws Exception if Jackson rejects the document */
    private Profile apply(final String body) throws Exception {
        return controller.applyPatches(read(body), current, Profile.class);
    }

    /** @param body JSON Patch document
     * @return operations in request order
     * @throws Exception if the document is malformed */
    private List<PatchOperation> read(final String body) throws Exception {
        return json.readValue(body, new TypeReference<List<PatchOperation>>() { });
    }

    /**
     * @param id immutable profile identifier
     * @param scale numeric setting
     * @param count positive setting
     * @param note optional setting whose wire name contains an escape
     * @param names ordered names
     */
    private record Profile(Long id, @Patchable double scale, @Patchable @Positive int count,
            @Patchable(ops = {ADD, REMOVE, REPLACE}) @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("a/b~") String note,
            @Patchable(elements = {ADD, REMOVE, MOVE}) List<String> names) {
    }

    /** @param id immutable rule identifier
     * @param description editable description */
    private record Rule(Long id, @Patchable String description) {
    }

    /** Collection values cannot be coerced into scalar settings. */
    @Test
    void rejectsArrayForScalarSetting() {
        assertThrows(IllegalArgumentException.class, () -> apply("""
                [{"op":"replace","path":"/count","value":[1]}]
                """));
    }

    /** The path to an element cannot bypass a read-only collection. */
    @Test
    void protectsElementsOfReadOnlyLists() {
        final var profile = new ReadOnly(List.of("original"));
        assertThrows(IllegalArgumentException.class, () -> controller.applyPatches(read("""
                [{"op":"replace","path":"/names/0","value":"changed"}]
                """), profile, ReadOnly.class));
        assertEquals(List.of("original"), profile.names());
    }

    /** @param names names visible to the client without edit permissions */
    private record ReadOnly(List<String> names) {
    }
}
