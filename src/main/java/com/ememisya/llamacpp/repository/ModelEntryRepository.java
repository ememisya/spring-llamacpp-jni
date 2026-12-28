package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence for the model catalog. */
public interface ModelEntryRepository extends JpaRepository<ModelEntry, Long> {

    /**
     * Excludes saved registrations from the model picker.
     *
     * @return working registrations in catalog order
     * @param owner normalized working catalog identifier
     */
    @Query("select model from ModelEntry model where model.workspace = :owner and model.savedState is null "
            + "order by model.catalogOrder asc nulls last, model.id asc")
    List<ModelEntry> listWorkingModels(@Param("owner") String owner);

    /**
     * @param purpose requested role
     * @return number of working registrations for the role, excluding saved copies
     * @param workspace logical session owner
     */
    long countByPurposeAndWorkspaceAndSavedStateIsNull(ModelPurpose purpose, String workspace);

    /**
     * Looks up a single registration in the working catalog.
     *
     * @param id model ID
     * @return working registration
     * @param workspace logical session owner
     */
    Optional<ModelEntry> findByIdAndWorkspaceAndSavedStateIsNull(Long id, String workspace);

    /**
     * Locks a model entry while updating its defaults.
     *
     * @param id model entry ID
     * @return locked entry, if present
     * @param owner normalized working catalog identifier
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select model from ModelEntry model where model.id = :id and model.workspace = :owner and model.savedState is null")
    Optional<ModelEntry> findForUpdateById(@Param("id") Long id, @Param("owner") String owner);
}
