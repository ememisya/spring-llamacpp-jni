package com.ememisya.llamacpp.model.patch;

import com.ememisya.llamacpp.patch.Patchable;
import java.util.List;

import static com.ememisya.llamacpp.model.patch.PatchOperationType.ADD;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.MOVE;
import static com.ememisya.llamacpp.model.patch.PatchOperationType.REMOVE;

/**
 * The HTTP representation of an ordered rule collection.
 *
 * @param <T> rule type
 * @param rules rules in evaluation order
 */
public record OrderedRules<T>(
        @Patchable(ops = {}, elements = {ADD, REMOVE, MOVE}) List<T> rules) {
}
