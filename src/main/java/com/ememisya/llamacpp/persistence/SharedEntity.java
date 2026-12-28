package com.ememisya.llamacpp.persistence;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/** Database identity for entities shared through ordered join tables. */
@MappedSuperclass
public abstract class SharedEntity {

    /** Assigned by the entity's own table. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** @return internal database key, excluded from client-supplied settings */
    @JsonIgnore
    public Long getId() {
        return id;
    }
}
