package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link ChatState} entities.
 */
public interface ChatStateRepository
        extends JpaRepository<ChatState, Long> {

    /**
     * Returns all log entries between two timestamps.
     *
     * @param start start timestamp (inclusive)
     * @param end end timestamp (inclusive)
     * @return list of matching log entries
     */
    List<ChatState> findByTimestampBetween(
            final LocalDateTime start,
            final LocalDateTime end);

    /**
     * Returns the most recent log entry that occurred before the supplied
     * timestamp.
     *
     * @param end upper timestamp bound
     * @return optional containing the matching log entry
     */
    Optional<ChatState>
            findFirstByTimestampLessThanOrderByTimestampDesc(
                    final LocalDateTime end);

    /**
     * Lists saved chat state identifiers for a year.
     *
     * @param year selected calendar year
     * @return identifiers for that year
     */
    @Query("SELECT c.id AS id, c.timestamp AS timestamp FROM ChatState c WHERE EXTRACT(YEAR FROM c.timestamp) = :year")
    List<ChatStateIdentifier> findByYear(@Param("year") final int year);

}
