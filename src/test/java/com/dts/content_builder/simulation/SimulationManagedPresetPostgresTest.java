package com.dts.content_builder.simulation;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.dts.content_builder.simulation.PresetFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Testcontainers
class SimulationManagedPresetPostgresTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test void managedEditsPreservePublishedDataAndCheckMediaBeforeSwitchingVersions() throws Exception {
        var db = PresetTestDatabase.create(postgres, false);
        db.flyway("24").migrate();
        var bank = db.publishBank("bank-one");
        var imported = db.repository().insert(CATALOG.snapshots(bank), ACTOR);
        for (var item : imported) db.repository().publish(item.presetVersionId(), item.snapshot(), ACTOR);
        assertFalse(MAPPER.writeValueAsString(imported.getFirst().snapshot()).contains("chapterQuota"));
        var media = mock(SimulationMediaClient.class);
        var service = new SimulationPresetService(CATALOG, db.repository(), db.banks(), media);
        var admin = new SimulationAdminReadService(db.banks(), db.repository());
        var chapterOne = bank.snapshot().scenarios().stream().filter(s -> s.chapterId() == 1).toList();
        var ids = chapterOne.stream().limit(10).map(SimulationBankModel.Scenario::scenarioId).toList();
        var quota = List.of(10, 0, 0, 0, 0, 0);
        try {
            authenticate("simulation-exam-sets:read");
            assertThrows(AccessDeniedException.class, () -> service.createDraft(edit(null, quota, List.of())));
            authenticate("simulation-exam-sets:read", "simulation-exam-sets:create", "simulation-exam-sets:update",
                    "simulation-exam-sets:publish", "simulation-scenarios:read", "simulation-scenarios:update");
            var scenario = chapterOne.getFirst();
            var edited = admin.editScenario(scenario.scenarioId(),
                    new SimulationAdminReadService.EditScenarioRequest("bank-one", "Tình huống mới", "Chương đổi tên"));
            assertEquals("Tình huống mới", edited.title());
            assertEquals(scenario.durationMs(), edited.durationMs());
            assertEquals(scenario.scoringTimeline(), edited.scoringTimeline());
            assertEquals("Chương đổi tên", admin.scenario(chapterOne.get(1).scenarioId(), null).chapterName());
            assertEquals(scenario.title(), db.banks().current().orElseThrow().snapshot().scenarios().getFirst().title());
            assertThrows(SimulationBankException.class, () -> admin.editScenario(scenario.scenarioId(),
                    new SimulationAdminReadService.EditScenarioRequest("bank-one", "Không lưu", " ")));
            assertEquals("Tình huống mới", admin.scenario(scenario.scenarioId(), null).title());

            var draft = service.createDraft(edit(null, quota, ids.subList(0, 3)));
            assertEquals("SIM-SET-16", draft.snapshot().code());
            assertEquals(3, admin.examSets(null, "DRAFT", "sim-set-16", 0, 20).getContent().getFirst().totalScenarios());
            assertEquals(draft.presetVersionId(), admin.examSets(null, null, null, 0, 20).getContent().getFirst().presetVersionId());
            assertThrows(SimulationPresetException.class, () -> service.publishDraft(draft.presetVersionId(), request(draft), "Bearer fixture"));
            assertThrows(SimulationPresetException.class, () -> service.saveDraft(draft.presetVersionId(),
                    edit(draft.manifestSha256(), quota, List.of(ids.getFirst(), ids.getFirst()))));
            var wrongQuota = service.saveDraft(draft.presetVersionId(), edit(draft.manifestSha256(), SimulationPresetService.DEFAULT_QUOTA, ids));
            assertThrows(SimulationPresetException.class, () -> service.publishDraft(draft.presetVersionId(), request(wrongQuota), "Bearer fixture"));
            var full = service.saveDraft(draft.presetVersionId(), edit(wrongQuota.manifestSha256(), quota, ids));
            assertEquals(409, assertThrows(SimulationPresetException.class, () -> service.saveDraft(draft.presetVersionId(),
                    edit(draft.manifestSha256(), quota, ids))).status());
            doThrow(SimulationBankException.unavailable()).when(media).verify(eq(scenario.videoMediaId()), any(), anyString());
            assertThrows(SimulationPresetException.class, () -> service.publishDraft(full.presetVersionId(), request(full), "Bearer fixture"));
            assertEquals(15, service.published().items().size());
            reset(media);
            var published = service.publishDraft(full.presetVersionId(), request(full), "Bearer fixture");
            assertEquals(16, service.published().items().size());
            assertEquals(quota, published.snapshot().chapterQuota());
            var revision = service.reviseDraft(published.presetVersionId());
            assertEquals(revision, service.reviseDraft(published.presetVersionId()));
            assertEquals("PUBLISHED", db.repository().find(published.presetVersionId()).orElseThrow().status());
            service.publishDraft(revision.presetVersionId(), request(revision), "Bearer fixture");
            assertEquals("ARCHIVED", db.repository().find(published.presetVersionId()).orElseThrow().status());
            assertEquals(16, service.published().items().size());
            assertEquals(409, assertThrows(SimulationPresetException.class,
                    () -> service.createDraft(edit(null, quota, ids))).status());
            var draftToDelete = service.createDraft(new SimulationPresetService.DraftEdit("bank-one", null, "Bản nháp xóa", quota, ids));
            assertEquals(409, assertThrows(SimulationPresetException.class,
                    () -> service.saveDraft(draftToDelete.presetVersionId(),
                            new SimulationPresetService.DraftEdit("bank-one", draftToDelete.manifestSha256(), "  đề kiểm thử ", quota, ids))).status());
            service.deleteDraft(draftToDelete.presetVersionId());
            assertTrue(db.repository().find(draftToDelete.presetVersionId()).isEmpty());
            var stale = service.createDraft(new SimulationPresetService.DraftEdit("bank-one", null, "Đề kiểm thử 2", quota, ids));
            db.publishBank("bank-two");
            assertEquals(409, assertThrows(SimulationPresetException.class,
                    () -> service.publishDraft(stale.presetVersionId(), request(stale), "Bearer fixture")).status());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static SimulationPresetService.DraftEdit edit(String hash, List<Integer> quota, List<UUID> ids) {
        return new SimulationPresetService.DraftEdit("bank-one", hash, "Đề kiểm thử", quota, ids);
    }

    private static SimulationPresetService.PublishRequest request(SimulationPresetModel.Version version) {
        return new SimulationPresetService.PublishRequest(version.manifestSha256());
    }

    private static void authenticate(String... capabilities) {
        var authorities = new java.util.ArrayList<SimpleGrantedAuthority>();
        authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
        for (var capability : capabilities) authorities.add(new SimpleGrantedAuthority("PERM_" + capability));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(ACTOR.toString(), null, authorities));
    }
}
