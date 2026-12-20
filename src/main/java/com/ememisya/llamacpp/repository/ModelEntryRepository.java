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
     * Excludes snapshot-owned registrations from the model picker.
     *
     * @return working registrations in catalog order
     */
    @Query("select model from ModelEntry model where model.snapshotState is null "
            + "order by model.catalogOrder asc nulls last, model.id asc")
    List<ModelEntry> listWorkingModels();

    /**
     * @param purpose requested role
     * @return number of working registrations for the role, excluding snapshot copies
     */
    long countByPurposeAndSnapshotStateIsNull(ModelPurpose purpose);

    /**
     * Looks up a single registration in the working catalog.
     *
     * @param id model ID
     * @return working registration
     */
    Optional<ModelEntry> findByIdAndSnapshotStateIsNull(Long id);

    /**
     * Locks a model entry while updating its defaults.
     *
     * @param id model entry ID
     * @return locked entry, if present
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select model from ModelEntry model where model.id = :id and model.snapshotState is null")
    Optional<ModelEntry> findForUpdateById(@Param("id") Long id);
}
