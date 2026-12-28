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
    @DisplayName("Should list saved states by year")
    void testFindByYear() {
        final LocalDateTime timestamp = LocalDateTime.of(2026, 5, 20, 12, 0);
        final ChatState savedState = new ChatState(timestamp, new ChatParams());
        savedState.setFeatureSlots(new FeatureSlots(null, null, null));
        savedState.setChatFlow(new ChatFlow());
        entityManager.persist(savedState);
        entityManager.persist(new ChatState(timestamp, new ChatParams()));

        final List<ChatStateIdentifier> results = repository.findByYear(2026);

        assertEquals(1, results.size());
        assertEquals(savedState.getId(), results.get(0).getId());
        assertEquals(timestamp, results.get(0).getTimestamp());
    }
}
