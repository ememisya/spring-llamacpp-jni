package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.FeatureSlots;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence for the shared feature slots. */
public interface FeatureSlotsRepository extends JpaRepository<FeatureSlots, Integer> {

    /**
     * Saves the working configuration together, including on the first save.
     *
     * @param bertId GoEmotions model ID
     * @param t5Id T5 model ID
     * @param ttsId Parler model ID
     * @param encoderScope scope of GoEmotion classification, stored as an enum name
     * @param ttsScope scope of T5 voice conditioning and Parler synthesis, stored as an enum name
     * @param loadOrder model residency policy, stored as an enum name
     * @param summaryId summary model ID
     */
    @Modifying
    @Query(value = """
            merge into feature_slots (id, bert_model_id, t5_model_id, tts_model_id, encoder_scope, tts_scope,
                load_order, summary_model_id)
                key (id)
            values (1, :bertId, :t5Id, :ttsId, :encoderScope, :ttsScope, :loadOrder,
                :summaryId)
            """, nativeQuery = true)
    void saveSelection(@Param("bertId") Long bertId, @Param("t5Id") Long t5Id,
            @Param("ttsId") Long ttsId, @Param("encoderScope") String encoderScope,
            @Param("ttsScope") String ttsScope, @Param("loadOrder") String loadOrder,
            @Param("summaryId") Long summaryId);

    /**
     * Clears any assignment held by a model whose role changed.
     *
     * @param modelId model entry that changed roles
     */
    @Modifying
    @Query(value = """
            update feature_slots set
                bert_model_id = case when bert_model_id = :modelId then null else bert_model_id end,
                t5_model_id = case when t5_model_id = :modelId then null else t5_model_id end,
                tts_model_id = case when tts_model_id = :modelId then null else tts_model_id end,
                summary_model_id = case when summary_model_id = :modelId then null else summary_model_id end
            where id = 1 and :modelId in (bert_model_id, t5_model_id, tts_model_id, summary_model_id)
            """, nativeQuery = true)
    void clearModel(@Param("modelId") Long modelId);
}
