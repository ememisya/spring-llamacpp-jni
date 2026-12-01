package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatParams;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link ChatParams} entities.
 */
public interface ChatParamsRepository extends JpaRepository<ChatParams, Long> {

    /**
     * Clears the model reference while retaining each saved parameter snapshot.
     *
     * @param modelId model being removed
     */
    @Modifying
    @Query("update ChatParams params set params.modelEntry = null where params.modelEntry.id = :modelId")
    void detachModel(@Param("modelId") Long modelId);
}
