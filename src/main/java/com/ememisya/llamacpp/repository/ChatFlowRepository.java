package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatFlow;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Persistence for the shared ordered set of chat flow rules. */
public interface ChatFlowRepository extends JpaRepository<ChatFlow, Integer> {

    /**
     * @return the owner's ordered rules, if configured
     * @param workspace logical session owner
     */
    Optional<ChatFlow> findByWorkspace(String workspace);

    /**
     * Atomically create or lock the working row without touching another user's flow.
     * @param workspace logical session owner
     */
    @Modifying
    @Query(value = """
            merge into chat_flow f using (values (cast(?1 as varchar))) v(owner_key)
            on f.workspace = v.owner_key
            when matched then update set workspace = v.owner_key
            when not matched then insert (id, workspace) values (next value for chat_flow_snapshot_seq, v.owner_key)
            """, nativeQuery = true)
    void lockForUpdate(String workspace);
}
