package com.ememisya.llamacpp.patch;

import com.ememisya.llamacpp.model.patch.PatchOperationType;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares the changes allowed on a JSON property. A setter takes precedence over the field. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT})
public @interface Patchable {

    /**
     * Declares which changes can target the annotated property directly.
     *
     * @return operations on the property itself
     */
    PatchOperationType[] ops() default PatchOperationType.REPLACE;

    /**
     * Controls permissions below a collection independently of the collection itself.
     *
     * @return operations on individual elements of an array property
     */
    PatchOperationType[] elements() default {};
}
