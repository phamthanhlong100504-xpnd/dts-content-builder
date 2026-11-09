package com.dts.content_builder.guide;

import com.dts.content_builder.simulation.SimulationBankRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.dts.content_builder.guide.GuideModel.*;

@Service
public class GuideService {
    private static final Set<String> LICENSES=Set.of("B","C1","C","D1","D2","D","BE","C1E","CE","D1E","D2E","DE");
    private final GuideRepository repository;
    private final SimulationBankRepository banks;
    private final GuideContent content;
    public GuideService(GuideRepository repository,SimulationBankRepository banks,GuideContent content) { this.repository=repository;this.banks=banks;this.content=content; }
    BankInfo bank() {
        var bank=banks.current().orElseThrow(GuideException::unavailable);var snapshot=bank.snapshot();
        if (!bank.status().equals("PUBLISHED") || !bank.current() || snapshot.chapters()==null || snapshot.scenarios()==null || snapshot.chapters().isEmpty() || snapshot.scenarios().isEmpty()) throw GuideException.unavailable();
        return new BankInfo(snapshot.bankVersion(),snapshot.chapters().size(),snapshot.scenarios().size(),List.of("Sớm","5 điểm","4 điểm","3 điểm","2 điểm","1 điểm","Muộn"),content.mockExam());
    }
    private Admin admin(UUID actor,State state,BankInfo bank) { return new Admin(actor.toString(),state.draft().revision(),state.draft(),state.published(),content.template(),bank,content.display(state.draft()),content.policy()); }
    public Current current(String licenseClass,String bankVersion,String userId) {
        UUID actor=GuideAccess.require("current");
        if (userId!=null && !actor.toString().equals(userId)) throw new org.springframework.security.access.AccessDeniedException("Guide scope does not match authenticated user");
        if (licenseClass==null || !LICENSES.contains(licenseClass)) throw new GuideException(403,"GUIDE-403-LICENSE","Simulation is not enabled for this license class");
        return repository.consistentRead(()->{
            var document=repository.current().orElseThrow(()->new GuideException(404,"GUIDE-404-UNPUBLISHED","No simulation guide has been published"));
            var bank=bank();if (bankVersion!=null && !bank.bankVersion().equals(bankVersion)) throw new GuideException(409,"GUIDE-409-BANK","The current bank changed. Reload the current simulation scope.");
            return new Current(new Scope(actor.toString(),licenseClass,bank.bankVersion()),content.display(document),bank,content.policy());
        });
    }
    public Admin admin() { UUID actor=GuideAccess.require("read");return repository.consistentRead(()->admin(actor,repository.state(),bank())); }
    public Admin save(JsonNode request) { UUID actor=GuideAccess.require("update");var input=content.save(request);BankInfo bank=repository.consistentRead(this::bank);return admin(actor,repository.save(input,actor),bank); }
    public Admin publish(JsonNode request) { UUID actor=GuideAccess.require("publish");long revision=content.publish(request);BankInfo bank=repository.consistentRead(this::bank);return admin(actor,repository.publish(revision,actor,content),bank); }
    public History history() { UUID actor=GuideAccess.require("read");return new History(actor.toString(),repository.history()); }
    public Revision version(long revision) { GuideAccess.require("read");if (revision<1) throw GuideException.invalid("revision must be positive");return repository.version(revision).orElseThrow(()->new GuideException(404,"GUIDE-404","Guide version not found")); }
}
