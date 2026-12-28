package com.ememisya.llamacpp.repository;

import com.ememisya.llamacpp.domain.ChatFlowEmotionCondition;
import com.ememisya.llamacpp.domain.ChatFlowModelCondition;
import com.ememisya.llamacpp.domain.ChatFlowRule;
import com.ememisya.llamacpp.domain.ChatMessage;
import com.ememisya.llamacpp.domain.ChatMessageRole;
import com.ememisya.llamacpp.domain.ChatState;
import com.ememisya.llamacpp.domain.ChatSummary;
import com.ememisya.llamacpp.domain.DraftReference;
import com.ememisya.llamacpp.domain.FluxParams;
import com.ememisya.llamacpp.domain.ImageDetails;
import com.ememisya.llamacpp.domain.ModelEntry;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.domain.StatePreferences;
import com.ememisya.llamacpp.domain.SummaryDetails;
import com.ememisya.llamacpp.domain.TtsDescriptionRule;
import com.ememisya.llamacpp.domain.TtsParams;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Exercise shared rows and parent-specific ordering across persistence contexts. */
@DataJpaTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:shared-entities",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SharedEntityRelationshipsTest {

    /** Database used to verify the links after reloading. */
    @Autowired
    private EntityManager entityManager;

    /** Force the next lookup to read the join tables. */
    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }

    /** Multiple profiles can be shared and selected independently by two registrations. */
    @Test
    void replacesOnlyTheFirstLinkAndKeepsOtherRegistrationsIntact() {
        final var first = new ModelEntry("First", "a.gguf", 0, ModelPurpose.TTS);
        final var second = new ModelEntry("Second", "b.gguf", 0, ModelPurpose.TTS);
        final var shared = first.getTtsParams();
        final var alternative = second.getTtsParams();
        first.getTtsProfiles().add(alternative);
        second.getTtsProfiles().add(shared);
        entityManager.persist(first);
        entityManager.persist(second);
        reload();

        final var edited = entityManager.find(ModelEntry.class, first.getId());
        final var other = entityManager.find(ModelEntry.class, second.getId());
        assertNotNull(shared.getId());
        assertNotEquals(shared.getId(), alternative.getId());
        assertSame(edited.getTtsParams(), other.getTtsProfiles().get(1));
        assertSame(other.getTtsParams(), edited.getTtsProfiles().get(1));
        edited.setTtsParams(new TtsParams(4, false, null, null, 1, null));
        reload();

        final var changed = entityManager.find(ModelEntry.class, first.getId());
        assertEquals(4, changed.getTtsParams().concurrentContexts());
        assertEquals(alternative.getId(), changed.getTtsProfiles().get(1).getId());
        entityManager.remove(changed);
        reload();
        final var remaining = entityManager.find(ModelEntry.class, second.getId());
        assertEquals(List.of(alternative.getId(), shared.getId()),
                remaining.getTtsProfiles().stream().map(TtsParams::getId).toList());
    }

    /** Shared attachments, preferences and generation details survive deletion of one state. */
    @Test
    void sharesSnapshotEntitiesWithoutSharingTranscriptOwnership() {
        final var preferences = new StatePreferences("en", "dark", 1, null, null, false, false, "draft", "", "", "River", null, null, null);
        final var firstImage = new DraftReference("one.png", "data:image/png;base64,AQ==");
        final var secondImage = new DraftReference("two.png", "data:image/png;base64,Ag==");
        final var transformer = new ModelEntry("Image", "image.gguf", 0, ModelPurpose.FLUX);
        final FluxParams params = transformer.getFluxParams();
        final var image = new ImageDetails("Sky", "Blue", null, null, "Image", ModelPurpose.FLUX, params, false);
        final var details = new SummaryDetails(1L, "Notes", 25, 38.5);
        entityManager.persist(transformer);
        final var first = new ChatState(LocalDateTime.now(), null);
        final var second = new ChatState(LocalDateTime.now(), null);
        first.configure("First", preferences, List.of(firstImage, secondImage));
        second.configure("Second", preferences, List.of(secondImage, firstImage));
        for (final var state : List.of(first, second)) {
            final var message = new ChatMessage(ChatMessageRole.ASSISTANT, "Image");
            message.setImageDetails(image);
            state.getMessages().add(message);
            state.getSummaries().add(new ChatSummary("Notes", List.of(), details));
            entityManager.persist(state);
        }
        reload();
        entityManager.remove(entityManager.find(ChatState.class, first.getId()));
        reload();

        final var saved = entityManager.find(ChatState.class, second.getId());
        assertEquals(preferences.getId(), saved.getPreferences().getId());
        assertEquals(List.of(secondImage.getId(), firstImage.getId()),
                saved.getDraftReferences().stream().map(DraftReference::getId).toList());
        assertEquals(details.getId(), saved.getSummaries().get(0).getDetails().getId());
        final var snapshot = saved.getMessages().get(0).getImageDetails();
        assertEquals(image.getId(), snapshot.getId());
        assertSame(entityManager.find(ModelEntry.class, transformer.getId()).getFluxParams(), snapshot.params());
    }

    /** Routing and speech rules may use the same condition in different positions. */
    @Test
    void sharesOrderedConditionsAcrossRuleTypes() {
        final var joy = new ChatFlowEmotionCondition("joy", "GT", 30.0, "AND");
        final var calm = new ChatFlowEmotionCondition("neutral", "GT", 10.0, "OR");
        final var previous = new ChatFlowModelCondition(1L, null);
        final var first = new ChatFlowRule();
        final var second = new ChatFlowRule();
        for (final var rule : List.of(first, second)) {
            rule.setTargetModelId(2L);
            rule.setPreviousModels(List.of(previous));
            rule.setEmotions(List.of(joy, calm));
            entityManager.persist(rule);
        }
        entityManager.persist(new TtsDescriptionRule("Voice", List.of(calm, joy)));
        reload();
        entityManager.remove(entityManager.find(ChatFlowRule.class, first.getId()));
        reload();

        final var saved = entityManager.find(ChatFlowRule.class, second.getId());
        assertEquals(previous.getId(), saved.getPreviousModels().get(0).getId());
        final var speech = entityManager.createQuery("from TtsDescriptionRule", TtsDescriptionRule.class).getSingleResult();
        assertSame(saved.getEmotions().get(0), speech.getEmotions().get(1));
        assertSame(saved.getEmotions().get(1), speech.getEmotions().get(0));
    }
}
