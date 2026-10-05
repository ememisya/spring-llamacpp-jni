package com.ememisya.llamacpp.model;

/** Operator connecting a condition to the previous condition in its group. */
public enum ChatFlowJoin {
    /** Requires both conditions. */
    AND,
    /** Allows either condition. */
    OR
}
