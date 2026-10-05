package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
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
     * @param year selected calendar year
     * @return identifiers for that year
     */
    @Query("""
            SELECT c.id AS id, c.timestamp AS timestamp FROM ChatState c
            WHERE EXTRACT(YEAR FROM c.timestamp) = :year AND c.featureSlots IS NOT NULL AND c.chatFlow IS NOT NULL
            """)
    List<ChatStateIdentifier> findByYear(@Param("year") final int year);

}
