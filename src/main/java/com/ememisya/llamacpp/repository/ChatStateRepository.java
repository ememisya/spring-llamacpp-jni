package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link ChatState} entities.
 */
public interface ChatStateRepository
        extends JpaRepository<ChatState, Long> {

    /**
     * Lists saved chat state identifiers for a year.
     *
     * @param year selected calendar year or null to include all years
     * @return saved state metadata, newest first
     */
    @Query("""
            SELECT c.id AS id, c.name AS name, c.timestamp AS timestamp, SIZE(c.modelEntries) AS modelCount,
                   active.label AS chatModelLabel, speech.label AS speechModelLabel
            FROM ChatState c JOIN c.featureSlots slots LEFT JOIN slots.ttsModel speech
            LEFT JOIN c.modelEntries active ON active.sourceModelId = c.selectedModelId
            WHERE (:year IS NULL OR EXTRACT(YEAR FROM c.timestamp) = :year) AND c.chatFlow IS NOT NULL
            ORDER BY c.timestamp DESC, c.id DESC
            """)
    List<ChatStateIdentifier> findByYear(@Param("year") final Integer year);

    /**
     * @param id saved state ID
     * @param name replacement name
     * @return number of states updated
     */
    @Modifying
    @Query("update ChatState c set c.name = :name where c.id = :id")
    int rename(@Param("id") Long id, @Param("name") String name);

}
