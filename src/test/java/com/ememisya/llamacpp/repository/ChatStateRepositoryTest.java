package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatFlow;
import com.ememisya.llamacpp.domain.ChatParams;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.FeatureSlots;
import com.ememisya.llamacpp.model.ChatStateIdentifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Data JPA integration tests for {@link ChatStateRepository}.
 */
@DataJpaTest
class ChatStateRepositoryTest {

    /**
     * Entity manager helper for test setups.
     */
    @Autowired
    private TestEntityManager entityManager;

    /**
     * Repository instance under test.
     */
    @Autowired
    private ChatStateRepository repository;

    /**
     * Default constructor required by Checkstyle.
     */
    ChatStateRepositoryTest() {
    }

    /**
     * Tests JPQL query selecting projection by year.
     */
    @Test
    @DisplayName("Should find log identifier models by year")
    void testFindByYear() {
        final LocalDateTime timestamp = LocalDateTime.of(2026, 5, 20, 12, 0);
        final ChatState snapshot = new ChatState(timestamp, new ChatParams());
        snapshot.setFeatureSlots(new FeatureSlots(null, null, null));
        snapshot.setChatFlow(new ChatFlow());
        entityManager.persist(snapshot);
        entityManager.persist(new ChatState(timestamp, new ChatParams()));

        final List<ChatStateIdentifier> results = repository.findByYear(2026);

        assertEquals(1, results.size());
        assertEquals(snapshot.getId(), results.get(0).getId());
        assertEquals(timestamp, results.get(0).getTimestamp());
    }
}
