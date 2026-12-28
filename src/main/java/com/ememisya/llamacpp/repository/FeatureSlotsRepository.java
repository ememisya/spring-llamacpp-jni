package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.FeatureSlots;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence for both the working configuration and saved assignments. */
public interface FeatureSlotsRepository extends JpaRepository<FeatureSlots, Integer> {

    /**
     * @return the configuration independent of saved chats, if one has been saved
     * @param workspace logical session owner
     */
    Optional<FeatureSlots> findByWorkspace(String workspace);
}
