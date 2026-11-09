package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.simulation.PresetFixtures.*;

class SimulationPresetCatalogTest {
    void invalid(JsonNode node)throws Exception{byte[] bytes=MAPPER.writeValueAsBytes(node);assertThrows(IllegalStateException.class,()->new SimulationPresetCatalog(MAPPER,SOURCE,bytes,SimulationSourceCatalog.sha(bytes),resource("simulation-scenarios.json")));}
    ArrayNode source()throws Exception{return (ArrayNode)MAPPER.readTree(resource("simulation-exam-sets.json"));}
    @Test void verifiedSourceHas15SetsCovering120WithUniqueOrderedTenAndQuota(){var s=CATALOG.source();assertEquals(15,s.totalSets());assertEquals(10,s.scenariosPerSet());assertEquals(List.of(2,1,2,1,2,2),s.chapterQuota());Set<Integer> coverage=new HashSet<>();for(var set:s.items()){assertEquals(10,new HashSet<>(set.scenarioIds()).size());coverage.addAll(set.scenarioIds());}assertEquals(120,coverage.size());}
    @Test void firstAndLastSetsKeepActualSourceOrder(){assertEquals(List.of(1,8,36,49,51,73,77,84,101,119),CATALOG.source().items().get(0).scenarioIds());assertEquals(List.of(1,29,30,47,57,73,76,83,91,100),CATALOG.source().items().get(14).scenarioIds());}
    @Test void mappingsResolveBankScenarioUUIDsWithoutTreatingSourceNumbersAsMediaIds(){var bank=bank("preset-map");var rows=CATALOG.snapshots(bank);assertEquals(15,rows.size());for(int i=0;i<15;i++){var s=rows.get(i);assertEquals(CATALOG.source().items().get(i).scenarioNumbers(),s.scenarios().stream().map(SimulationBankModel.Scenario::scenarioNumber).toList());for(var scenario:s.scenarios())assertTrue(bank.snapshot().scenarios().contains(scenario));assertEquals(35,s.passingScore());assertEquals(50,s.maxTotalScore());assertEquals(bank.snapshot().scoringVersion(),s.scoringVersion());}}
    @Test void draftBankCannotSupplyPresetSnapshot(){var b=bank("draft");var draft=new SimulationBankModel.Bank(b.snapshot(),"DRAFT",false,b.createdBy(),b.createdAt(),null,null);assertEquals(409,assertThrows(SimulationPresetException.class,()->CATALOG.snapshots(draft)).status());}
    @Test void nonCurrentBankCannotSupplyNewPresetSnapshot(){var b=bank("old");var old=new SimulationBankModel.Bank(b.snapshot(),"PUBLISHED",false,b.createdBy(),b.createdAt(),b.publishedBy(),b.publishedAt());assertThrows(SimulationPresetException.class,()->CATALOG.snapshots(old));}
    @Test void changedScoringOrContentInPublishedBankIsRejected(){var b=bank("changed");var s=b.snapshot();var changed=new SimulationBankModel.Snapshot(s.bankVersion(),s.contentVersion(),s.assetVersion(),"changed",s.sourceSha256(),s.assetManifestSha256(),s.manifestSha256(),s.chapters(),s.scenarios());assertThrows(SimulationPresetException.class,()->CATALOG.snapshots(new SimulationBankModel.Bank(changed,"PUBLISHED",true,b.createdBy(),b.createdAt(),b.publishedBy(),b.publishedAt())));}
    @Test void duplicateScenarioWithinOneSetIsRejected()throws Exception{var s=source();((ArrayNode)s.get(0).get("scenario_ids")).set(1,s.get(0).get("scenario_ids").get(0));invalid(s);}
    @Test void quotaViolationIsRejected()throws Exception{var s=source();var a=((ObjectNode)s.get(0)).putArray("scenario_ids");for(int n=1;n<=10;n++)a.add(n);invalid(s);}
    @Test void incompleteSourceCoverageIsRejected()throws Exception{var s=source();for(int i=1;i<15;i++)((ObjectNode)s.get(i)).set("scenario_ids",s.get(0).get("scenario_ids").deepCopy());invalid(s);}
    @Test void missingSetOrWrongThresholdIsRejected()throws Exception{var s=source();s.remove(14);invalid(s);s=source();((ObjectNode)s.get(0)).put("passing_score",34);invalid(s);}
    @Test void unexpectedFieldOrUnknownScenarioIsRejected()throws Exception{var s=source();((ObjectNode)s.get(0)).put("userId","spoof");invalid(s);s=source();((ArrayNode)s.get(0).get("scenario_ids")).set(0,IntNode.valueOf(121));invalid(s);}
    @Test void checksumTamperingIsRejectedAndCrlfIsNormalized()throws Exception{byte[] bytes=resource("simulation-exam-sets.json");assertThrows(IllegalStateException.class,()->new SimulationPresetCatalog(MAPPER,SOURCE,bytes,"0".repeat(64),resource("simulation-scenarios.json")));String lf=new String(bytes,java.nio.charset.StandardCharsets.UTF_8).replace("\r\n","\n");var crlf=new SimulationPresetCatalog(MAPPER,SOURCE,lf.replace("\n","\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8),SimulationPresetCatalog.SOURCE_SHA,resource("simulation-scenarios.json"));assertEquals(CATALOG.source(),crlf.source());}
}
