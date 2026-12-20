package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.FeatureSlots;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Persistence for both the working configuration and snapshot-owned assignments. */
public interface FeatureSlotsRepository extends JpaRepository<FeatureSlots, Integer> {

    /** @return the configuration independent of saved chats, if one has been saved */
    @Query("select slots from FeatureSlots slots where not exists "
            + "(select state.id from ChatState state where state.featureSlots = slots)")
    Optional<FeatureSlots> findWorking();
}
