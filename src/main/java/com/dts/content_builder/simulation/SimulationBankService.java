package com.dts.content_builder.simulation;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.UUID;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@Service
public class SimulationBankService {
    private final SimulationSourceCatalog source; private final SimulationBankRepository repository; private final SimulationMediaClient media;
    public SimulationBankService(SimulationSourceCatalog source,SimulationBankRepository repository,SimulationMediaClient media) { this.source = source; this.repository = repository; this.media = media; }
    public Source source() { SimulationBankAccess.require("read"); return source.source(); }
    public List<Bank> list() { SimulationBankAccess.require("read"); return repository.list(); }
    public Bank get(String version) { SimulationBankAccess.require("read"); return find(version); }
    public List<Binding> resolve(String bearer) { SimulationBankAccess.require("create"); return media.resolve(source,bearer); }
    public Bank importBank(ImportRequest request,String bearer) {
        UUID actor = SimulationBankAccess.require("create"); Snapshot snapshot = source.snapshot(request);
        var old = repository.find(snapshot.bankVersion());
        if (old.isPresent()) {
            if (!old.get().snapshot().manifestSha256().equals(snapshot.manifestSha256())) throw SimulationBankException.conflict("Bank version has different bindings");
            return old.get();
        }
        media.verify(snapshot,bearer); return repository.insert(snapshot,actor);
    }
    public Bank publish(String version,String bearer) {
        UUID actor = SimulationBankAccess.require("publish"); Bank bank = find(version);
        if (bank.status().equals("PUBLISHED")) return bank;
        // Existing V1 import/publish route is portable-source-only. A bank modified in
        // the Admin draft workspace must go through independent approval and release;
        // it must NEVER inherit the legacy one-click V1 publication permission.
        Snapshot portable;
        try {
            var bindings=bank.snapshot().scenarios().stream()
                .map(s->new Binding(s.scenarioNumber(),s.videoMediaId(),s.thumbnailMediaId())).toList();
            portable=source.snapshot(new ImportRequest(version,bindings));
        } catch(RuntimeException invalidPortable) {
            throw SimulationBankException.conflict("Edited bank requires approved release, not legacy publication");
        }
        if(!bank.snapshot().equals(portable))
            throw SimulationBankException.conflict("Edited bank requires approved release, not legacy publication");
        media.verify(bank.snapshot(),bearer); return repository.publish(bank.snapshot(),actor);
    }
    private Bank find(String version) { return repository.find(version).orElseThrow(() -> new SimulationBankException(404,"SIM-404","Simulation bank not found")); }
    // Package scope: only the controller that verifies the dedicated service token invokes this path.
    Bank published(String version) {
        Bank bank = version == null ? repository.current().orElseThrow(() -> new SimulationBankException(404,"SIM-404","No published simulation bank")) : find(version);
        if (!bank.status().equals("PUBLISHED")) throw new SimulationBankException(404,"SIM-404","Published bank not found"); return bank;
    }
    PublishedBank publishedWithDisplayNames(String version) {
        var bank = published(version);
        return new PublishedBank(bank.snapshot(), bank.status(), bank.current(), bank.createdBy(), bank.createdAt(),
                bank.publishedBy(), bank.publishedAt(), repository.displayNames(bank.snapshot().bankVersion()));
    }
}
