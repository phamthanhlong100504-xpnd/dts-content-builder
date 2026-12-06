package com.dts.content_builder.simulation;

import org.springframework.stereotype.Service;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;

@Service
public class SimulationPresetService {
    static final List<Integer> DEFAULT_QUOTA = List.of(2, 1, 2, 1, 2, 2);
    private static final String MANAGED_SOURCE = "admin-simulation-presets-v1";
    public record DraftEdit(String bankVersion, String expectedHash, String title, List<Integer> chapterQuota,
                            List<UUID> orderedScenarioIds) {}
    public record PublishRequest(String expectedHash) {}
    private final SimulationPresetCatalog catalog;private final SimulationPresetRepository presets;private final SimulationBankRepository banks;private final SimulationMediaClient media;
    public SimulationPresetService(SimulationPresetCatalog catalog,SimulationPresetRepository presets,SimulationBankRepository banks,SimulationMediaClient media){this.catalog=catalog;this.presets=presets;this.banks=banks;this.media=media;}
    public Source source(){SimulationBankAccess.require("read");return catalog.source();}
    public List<Version> list(){SimulationBankAccess.require("read");return presets.list();}
    public Version get(UUID id){SimulationBankAccess.require("read");return find(id);}
    private Version find(UUID id){if(id==null)throw SimulationPresetException.invalid("A version UUID is required");return presets.find(id).orElseThrow(SimulationPresetException::missing);}
    private SimulationBankModel.Bank bank(){return banks.current().orElseThrow(()->SimulationPresetException.conflict("A current published bank is required"));}

    public Version createDraft(DraftEdit edit) {
        UUID actor = SimulationAdminAccess.require("simulation-exam-sets", "create");
        var current = editorBank(edit);
        String lineage = newDraftSource();
        return presets.createManaged(current.bankVersion(), actor, number -> draft(current, number,
                String.format(Locale.ROOT, "SIM-SET-%02d", number), lineage, edit));
    }

    public Version reviseDraft(UUID id) {
        UUID actor = SimulationAdminAccess.require("simulation-exam-sets", "update");
        var current = bank().snapshot();
        return presets.reviseManaged(id, current.bankVersion(), actor, old -> draft(current, old.sourceSetId(),
                old.code(), newDraftSource(), new DraftEdit(current.bankVersion(), null, old.title(),
                        effectiveQuota(old), old.scenarios().stream().map(SimulationBankModel.Scenario::scenarioId).toList())));
    }

    public Version saveDraft(UUID id, DraftEdit edit) {
        SimulationAdminAccess.require("simulation-exam-sets", "update");
        var current = editorBank(edit);
        requireHash(edit.expectedHash());
        return presets.saveManaged(id, edit.expectedHash(), current.bankVersion(),
                old -> draft(current, old.sourceSetId(), old.code(), managed(old) ? old.sourceSha256() : newDraftSource(), edit));
    }

    public void deleteDraft(UUID id) {
        SimulationAdminAccess.require("simulation-exam-sets", "update");
        if (id == null) {
            throw SimulationPresetException.invalid("Thiếu mã phiên bản đề thi cần xóa.");
        }
        presets.deleteDraft(id);
    }

    public Version publishDraft(UUID id, PublishRequest request, String bearer) {
        UUID actor = SimulationAdminAccess.require("simulation-exam-sets", "publish");
        String expected = request == null ? null : request.expectedHash();
        requireHash(expected);
        var version = find(id);
        if (!version.manifestSha256().equals(expected)) {
            throw SimulationPresetException.conflict("Bản nháp đã thay đổi. Tải lại trước khi công bố.");
        }
        if ("PUBLISHED".equals(version.status()) && version.current()) return version;
        if (!"DRAFT".equals(version.status())) throw SimulationPresetException.conflict("Chỉ có thể công bố bản nháp.");
        var snapshot = version.snapshot();
        var current = bank();
        if (!snapshot.bankVersion().equals(current.snapshot().bankVersion())
                || !snapshot.bankManifestSha256().equals(current.snapshot().manifestSha256())) {
            throw SimulationPresetException.conflict("Ngân hàng hiện hành đã thay đổi. Hãy soạn đề từ ngân hàng đang dùng.");
        }
        if (!managed(snapshot) && !catalog.snapshots(current).contains(snapshot)) {
            throw SimulationPresetException.conflict("Bản nháp có sẵn cần được lưu lại trước khi công bố.");
        }
        var selected = select(current.snapshot(), snapshot.scenarios().stream()
                .map(SimulationBankModel.Scenario::scenarioId).toList());
        if (!selected.equals(snapshot.scenarios()) || selected.size() != 10) {
            throw SimulationPresetException.invalid("Cần đúng 10 tình huống hợp lệ để công bố.");
        }
        var quota = validateQuota(effectiveQuota(snapshot));
        for (int chapter = 1; chapter <= quota.size(); chapter++) {
            int chapterId = chapter;
            if (selected.stream().filter(s -> s.chapterId() == chapterId).count() != quota.get(chapter - 1)) {
                throw SimulationPresetException.invalid("Số tình huống của chương " + chapter + " chưa đúng cơ cấu.");
            }
        }
        for (var scenario : selected) {
            try {
                media.verify(scenario.videoMediaId(), scenario.video(), bearer);
            } catch (SimulationBankException exception) {
                throw new SimulationPresetException(exception.status(), "SIM-PRESET-" + exception.status(),
                        "Không xác minh được video của tình huống " + scenario.scenarioNumber() + ".");
            }
        }
        return presets.publish(id, snapshot, actor);
    }

    private SimulationBankModel.Snapshot editorBank(DraftEdit edit) {
        if (edit == null || edit.bankVersion() == null) throw SimulationPresetException.invalid("Thiếu ngân hàng tình huống.");
        var current = bank().snapshot();
        if (!current.bankVersion().equals(edit.bankVersion())) {
            throw SimulationPresetException.conflict("Ngân hàng hiện hành đã thay đổi. Hãy tải lại trang.");
        }
        return current;
    }

    private static PresetSnapshot draft(SimulationBankModel.Snapshot bank, int number, String code, String lineage, DraftEdit edit) {
        String title = SimulationAdminReadService.displayName(edit.title());
        var quota = validateQuota(edit.chapterQuota());
        var selected = select(bank, edit.orderedScenarioIds());
        return new PresetSnapshot(MANAGED_SOURCE, lineage, number, code, title, number,
                bank.bankVersion(), bank.manifestSha256(), bank.scoringVersion(), 10, 50, 35, selected, quota);
    }

    private static List<SimulationBankModel.Scenario> select(SimulationBankModel.Snapshot bank, List<UUID> ids) {
        if (ids == null || ids.size() > 10 || ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size() != ids.size()) {
            throw SimulationPresetException.invalid("Chọn tối đa 10 tình huống khác nhau.");
        }
        var byId = new HashMap<UUID, SimulationBankModel.Scenario>();
        bank.scenarios().forEach(s -> byId.put(s.scenarioId(), s));
        return ids.stream().map(id -> {
            var row = byId.get(id);
            if (row == null) throw SimulationPresetException.invalid("Có tình huống không thuộc ngân hàng hiện hành.");
            return row;
        }).toList();
    }

    static List<Integer> effectiveQuota(PresetSnapshot snapshot) {
        return snapshot.chapterQuota() == null ? DEFAULT_QUOTA : snapshot.chapterQuota();
    }

    private static List<Integer> validateQuota(List<Integer> quota) {
        if (quota == null || quota.size() != 6 || quota.stream().anyMatch(n -> n == null || n < 0 || n > 10)
                || quota.stream().mapToInt(Integer::intValue).sum() != 10) {
            throw SimulationPresetException.invalid("Cơ cấu cần có số lượng cho 6 chương và tổng bằng 10.");
        }
        return List.copyOf(quota);
    }

    private static boolean managed(PresetSnapshot snapshot) {
        return MANAGED_SOURCE.equals(snapshot.sourceVersion());
    }

    private static String newDraftSource() {
        return SimulationSourceCatalog.sha(UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void requireHash(String expected) {
        if (expected == null || !expected.matches("[a-f0-9]{64}")) throw SimulationPresetException.invalid("Thiếu mã kiểm tra bản nháp.");
    }
    public List<Version> importSource(ImportRequest request,String bearer){
        UUID actor=SimulationBankAccess.require("create");var bank=bank();
        if(request==null||!bank.snapshot().bankVersion().equals(request.bankVersion())||!catalog.source().sourceSha256().equals(request.sourceSha256()))throw SimulationPresetException.conflict("Import source or current bank changed");
        var snapshots=catalog.snapshots(bank);List<Version> existing=new ArrayList<>();for(var snapshot:snapshots)presets.find(snapshot).ifPresent(existing::add);
        if(existing.size()==15)return List.copyOf(existing);
        // Verify each distinct source video once; imports never re-upload or move objects.
        for(var scenario:bank.snapshot().scenarios())media.verify(scenario.videoMediaId(),scenario.video(),bearer);
        return presets.insert(snapshots,actor);
    }
    public Version publish(UUID id,String bearer){
        UUID actor=SimulationBankAccess.require("publish");Version old=find(id);
        if("PUBLISHED".equals(old.status()))return old;
        if(!"DRAFT".equals(old.status()))throw SimulationPresetException.conflict("Archived preset versions cannot be republished");
        var current=bank();var candidates=catalog.snapshots(current);
        if(candidates.stream().noneMatch(s->s.equals(old.snapshot())))throw SimulationPresetException.conflict("Draft is not bound to the current verified bank/source");
        for(var scenario:old.snapshot().scenarios())media.verify(scenario.videoMediaId(),scenario.video(),bearer);
        return presets.publish(id,old.snapshot(),actor);
    }
    public Version archive(UUID id){return presets.archive(id,SimulationBankAccess.require("publish"));}
    Catalog published(){var bank=bank();return new Catalog(bank.snapshot().bankVersion(),bank.snapshot().manifestSha256(),presets.current(bank.snapshot().bankVersion()));}
    Version published(UUID id){var old=find(id);var bank=bank();if(!"PUBLISHED".equals(old.status())||!old.current()||!old.snapshot().bankVersion().equals(bank.snapshot().bankVersion())||!old.snapshot().bankManifestSha256().equals(bank.snapshot().manifestSha256()))throw SimulationPresetException.missing();return old;}
}
