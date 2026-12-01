package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatFlow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Persistence for the shared ordered set of chat flow rules. */
public interface ChatFlowRepository extends JpaRepository<ChatFlow, Integer> {

    /** Creates the shared row if needed and locks it for the duration of a write transaction. */
    @Modifying
    @Query(value = "merge into chat_flow (id) key (id) values (1)", nativeQuery = true)
    void lockForUpdate();
}
