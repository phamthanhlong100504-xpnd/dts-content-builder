package com.dts.content_builder.simulation;

import static com.dts.content_builder.simulation.SimulationBankModel.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

/** Pure V1 structural and playback-boundary rules; no learner scoring or result writes. */
final class SimulationAdminDraftRules {
    private SimulationAdminDraftRules() {}
    static void timeline(Timeline t,int duration) {
        if(t==null || duration<=0 || t.t5StartMs()<0 || t.t4StartMs()<=t.t5StartMs() ||
           t.t3StartMs()<=t.t4StartMs() || t.t2StartMs()<=t.t3StartMs() ||
           t.t1StartMs()<=t.t2StartMs() || t.t0EndMs()<=t.t1StartMs() ||
           t.t0EndMs()>duration)throw SimulationBankException.invalid("Invalid scoring timeline or video duration");
    }
    /** Boundary parity with Practice SimulationLearningRules.score: start inclusive, end inclusive for level 1. */
    static int preview(Timeline t,int response) {
        if(response<t.t5StartMs() || response>t.t0EndMs())return 0;
        if(response<t.t4StartMs())return 5;
        if(response<t.t3StartMs())return 4;
        if(response<t.t2StartMs())return 3;
        if(response<t.t1StartMs())return 2;
        return 1;
    }
    static void validate(Snapshot bank) {
        if(bank==null || bank.bankVersion()==null || !bank.bankVersion().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}") ||
           bank.chapters()==null || bank.chapters().size()!=6 || bank.scenarios()==null || bank.scenarios().size()!=120 ||
           !digest(bank.sourceSha256()) || !digest(bank.assetManifestSha256()) || !digest(bank.manifestSha256()))
            throw SimulationBankException.invalid("Bank must contain six chapters and 120 scenarios");
        int[] quotas={29,14,20,10,17,30};int[] actual=new int[6];int previousChapter=1;
        Set<UUID> ids=new HashSet<>(),mediaIds=new HashSet<>();
        for(int i=0;i<6;i++) {
            Chapter c=bank.chapters().get(i);
            if(c==null || c.chapterId()!=i+1 || c.name()==null || c.name().isBlank() || c.name().length()>200 ||
               c.totalScenarios()!=quotas[i])throw SimulationBankException.invalid("Invalid V1 chapter quotas");
        }
        for(int i=0;i<120;i++) {
            Scenario s=bank.scenarios().get(i);
            if(s==null || s.scenarioId()==null || !ids.add(s.scenarioId()) || s.scenarioNumber()!=i+1 ||
               s.chapterId()<1 || s.chapterId()>6 || s.chapterId()<previousChapter ||
               s.title()==null || s.title().isBlank() || s.title().length()>2000 ||
               s.hazardSign()==null || s.hazardSign().isBlank() || s.recognitionTip()==null || s.recognitionTip().isBlank() ||
               s.videoMediaId()==null || s.thumbnailMediaId()==null || !mediaIds.add(s.videoMediaId()) ||
               !mediaIds.add(s.thumbnailMediaId()) || s.video()==null || s.thumbnail()==null)
                throw SimulationBankException.invalid("Invalid scenario, stable identity or media reference");
            timeline(s.scoringTimeline(),s.durationMs());
            if(!"video/mp4".equals(s.video().mimeType()) || !"image/webp".equals(s.thumbnail().mimeType()) ||
               !digest(s.video().sha256()) || !digest(s.thumbnail().sha256()) ||
               s.video().durationMs()==null || s.video().videoTrackDurationMs()==null ||
               s.video().durationMs()!=s.durationMs() || s.video().videoTrackDurationMs()<s.scoringTimeline().t0EndMs() ||
               s.video().fileName()==null || !s.video().fileName().toLowerCase(Locale.ROOT).endsWith(".mp4") ||
               s.thumbnail().fileName()==null || !s.thumbnail().fileName().toLowerCase(Locale.ROOT).endsWith(".webp"))
                throw SimulationBankException.invalid("Media metadata does not match scoring/video requirements");
            actual[s.chapterId()-1]++;previousChapter=s.chapterId();
        }
        if(!Arrays.equals(quotas,actual))throw SimulationBankException.invalid("Wrong V1 chapter distribution");
    }
    static boolean digest(String s){return s!=null && s.matches("[a-f0-9]{64}");}
    static String hash(ObjectMapper mapper,Snapshot bank) {
        ObjectNode node=mapper.valueToTree(bank);node.remove("manifestSha256");
        return SimulationSourceCatalog.sha(node.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    static Snapshot build(ObjectMapper mapper,Snapshot old,String version,List<Chapter> chapters,List<Scenario> scenarios) {
        var content=scenarios.stream().map(s->List.of(s.scenarioId(),s.scenarioNumber(),s.chapterId(),s.title(),s.hazardSign(),s.recognitionTip())).toList();
        var scoring=scenarios.stream().map(Scenario::scoringTimeline).toList();
        var media=scenarios.stream().map(s->List.of(s.videoMediaId(),s.thumbnailMediaId(),s.video().sha256(),s.thumbnail().sha256())).toList();
        String sourceSha=SimulationSourceCatalog.sha(mapper.valueToTree(List.of(chapters,content)).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String assetSha=SimulationSourceCatalog.sha(mapper.valueToTree(media).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String scoringSha=SimulationSourceCatalog.sha(mapper.valueToTree(scoring).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Snapshot provisional=new Snapshot(version,"admin-"+version,"assets-"+assetSha.substring(0,16),"scoring-"+scoringSha,
            sourceSha,assetSha,"0".repeat(64),List.copyOf(chapters),List.copyOf(scenarios));
        return new Snapshot(version,provisional.contentVersion(),provisional.assetVersion(),provisional.scoringVersion(),
            sourceSha,assetSha,hash(mapper,provisional),provisional.chapters(),provisional.scenarios());
    }
}
