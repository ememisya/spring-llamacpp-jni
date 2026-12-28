package com.ememisya.llamacpp.domain;

import com.ememisya.llamacpp.persistence.SharedEntity;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** An image attached to an unsent prompt. */
@Entity
@Table(name = "draft_reference")
@Immutable
public class DraftReference extends SharedEntity {

    /** Original file name. */
    private String name;

    /** Embedded image used in the saved draft. */
    @Lob
    private String url;

    /** Constructor for JPA. */
    protected DraftReference() {
    }

    /**
     * @param name original file name
     * @param url embedded image used in the saved draft
     */
    @JsonCreator
    public DraftReference(
            @JsonProperty("name") final String name,
            @JsonProperty("url") final String url) {
        if (url == null || !(url.startsWith("data:image/jpeg;base64,") || url.startsWith("data:image/png;base64,"))) {
            throw new IllegalArgumentException("The saved draft needs an embedded image");
        }
        this.name = name;
        this.url = url;
    }

    /** @return original file name */
    @JsonProperty("name")
    public String name() {
        return name;
    }

    /** @return embedded image used in the saved draft */
    @JsonProperty("url")
    public String url() {
        return url;
    }
}
