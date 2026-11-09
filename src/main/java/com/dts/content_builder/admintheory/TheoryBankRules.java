package com.dts.content_builder.admintheory;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;

/** The published 2026 V1 policy remains exact; changing it requires a separately approved policy. */
public final class TheoryBankRules {
    private TheoryBankRules() {}
    static final String V1="dts-2026-600-v1";
    static final List<String> LICENSES=List.of("A1","A","B1","B","C1","C","D1","D2","D","BE","C1E","CE","D1E","D2E","DE");
    static final int[] DISTRIBUTION={0,180,25,58,37,185,115};
    static final Set<String> EDITABLE=Set.of("chapterId","questionText","options","explanation","isCritical",
            "applicableLicenses","criticalLicenses","mediaFileIds");
    private static final Pattern UUID_SHAPE=Pattern.compile("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    static final Pattern BANK_VERSION=Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    public record Stats(int questions,int critical,int withMedia,int[] chapters,Map<String,Integer> byLicense,
                        Map<String,Integer> criticalByLicense,List<String> errors) {}
    static boolean validVersion(String s){return s!=null && BANK_VERSION.matcher(s).matches();}
    static List<String> stringArray(JsonNode n){
        if(n==null||!n.isArray())return null;
        List<String> ret=new ArrayList<>();
        for(JsonNode x:n){if(!x.isTextual()||x.asText().isBlank())return null;ret.add(x.asText());}
        return ret;
    }
    public static List<String> questionErrors(JsonNode p,int expectedId) {
        List<String> errors=new ArrayList<>();
        if(p==null||!p.isObject()){errors.add("QUESTION_INVALID");return errors;}
        if(!p.path("sourceQuestionId").isIntegralNumber()||p.path("sourceQuestionId").asInt()!=expectedId)
            errors.add("SOURCE_ID_CHANGED");
        if(!p.path("questionId").isTextual()) errors.add("QUESTION_ID_MISSING");
        if(!p.path("chapterId").isIntegralNumber()||p.path("chapterId").asInt()<1||p.path("chapterId").asInt()>6)
            errors.add("CHAPTER_INVALID");
        if(!p.path("questionText").isTextual()||p.path("questionText").asText().isBlank()||
                p.path("questionText").asText().length()>50000) errors.add("TEXT_INVALID");
        JsonNode options=p.path("options");
        if(!options.isArray()||options.size()<2||options.size()>50) errors.add("OPTIONS_COUNT_INVALID");
        else {
            int correct=0; Set<Integer> ranks=new HashSet<>(); Set<String> ids=new HashSet<>();
            for(JsonNode opt:options){
                if(!opt.isObject()||!opt.path("id").isTextual()||!UUID_SHAPE.matcher(opt.path("id").asText()).matches()||!ids.add(opt.path("id").asText())||
                    !opt.path("content").isTextual()||opt.path("content").asText().isBlank()||
                    !opt.path("sortOrder").isIntegralNumber()||opt.path("sortOrder").asInt()<0||
                    !ranks.add(opt.path("sortOrder").asInt())||!opt.path("isCorrect").isBoolean()){
                    errors.add("OPTION_INVALID");break;
                }
                if(opt.path("isCorrect").asBoolean())correct++;
            }
            if(correct!=1)errors.add("CORRECT_ANSWER_INVALID");
            if(!p.path("correctAnswer").isIntegralNumber()||p.path("correctAnswer").asInt()<1||
               p.path("correctAnswer").asInt()>options.size()||
               !options.get(p.path("correctAnswer").asInt()-1).path("isCorrect").asBoolean(false))
                errors.add("CORRECT_ANSWER_INDEX_INVALID");
        }
        if(!p.path("isCritical").isBoolean())errors.add("CRITICAL_INVALID");
        List<String> applicable=stringArray(p.path("applicableLicenses"));
        List<String> critical=stringArray(p.path("criticalLicenses"));
        if(applicable==null||applicable.isEmpty()||!LICENSES.containsAll(applicable)||
                new HashSet<>(applicable).size()!=applicable.size())errors.add("LICENSES_INVALID");
        if(critical==null||!LICENSES.containsAll(critical)||new HashSet<>(critical).size()!=critical.size()||
                applicable==null||!applicable.containsAll(critical))errors.add("CRITICAL_LICENSES_INVALID");
        if(critical!=null && p.path("isCritical").isBoolean() &&
                p.path("isCritical").asBoolean()!=!critical.isEmpty())errors.add("CRITICAL_FLAG_MISMATCH");
        List<String> media=stringArray(p.path("mediaFileIds"));
        if(media==null||media.size()>20||new HashSet<>(media).size()!=media.size()||
                media.stream().anyMatch(id->!UUID_SHAPE.matcher(id).matches()))errors.add("MEDIA_REFERENCE_INVALID");
        if(!p.path("explanation").isTextual())errors.add("EXPLANATION_INVALID");
        return errors;
    }
    public static Stats checkBank(List<JsonNode> payloads){
        List<String> errors=new ArrayList<>();
        int[] chapters=new int[7];int critical=0;int withMedia=0;Set<Integer> ids=new HashSet<>();
        Map<String,Integer> applicable=new LinkedHashMap<>(),criticalBy=new LinkedHashMap<>();
        for(String c:LICENSES){applicable.put(c,0);criticalBy.put(c,0);}
        for(JsonNode p:payloads){
            int id=p.path("sourceQuestionId").asInt(-1);
            if(id<1||id>600||!ids.add(id)){errors.add("SOURCE_ID_DUPLICATE_OR_INVALID");continue;}
            if(!questionErrors(p,id).isEmpty())errors.add("QUESTION_"+id+"_INVALID");
            int chapter=p.path("chapterId").asInt(-1);
            if(chapter>=1&&chapter<=6)chapters[chapter]++;
            if(p.path("isCritical").asBoolean(false))critical++;
            JsonNode media=p.path("mediaFileIds");if(media.isArray() && !media.isEmpty())withMedia++;
            List<String> licenses=stringArray(p.path("applicableLicenses"));
            if(licenses!=null)for(String license:licenses)if(applicable.containsKey(license))applicable.merge(license,1,Integer::sum);
            List<String> crit=stringArray(p.path("criticalLicenses"));
            if(crit!=null)for(String license:crit)if(criticalBy.containsKey(license))criticalBy.merge(license,1,Integer::sum);
        }
        if(payloads.size()!=600||ids.size()!=600)errors.add("EXPECTED_600_QUESTIONS");
        if(critical!=60)errors.add("EXPECTED_60_CRITICAL");
        if(withMedia!=318)errors.add("EXPECTED_318_IMAGE_REFERENCES_V1_POLICY");
        for(int c=1;c<=6;c++)if(chapters[c]!=DISTRIBUTION[c])errors.add("CHAPTER_"+c+"_COUNT_MISMATCH");
        for(String c:LICENSES){
            int count=(c.equals("A1")||c.equals("A"))?250:c.equals("B1")?300:600;
            int crit=(c.equals("A1")||c.equals("A"))?20:c.equals("B1")?30:60;
            if(!Objects.equals(applicable.get(c),count)||!Objects.equals(criticalBy.get(c),crit))
                errors.add("LICENSE_POLICY_"+c+"_MISMATCH");
        }
        return new Stats(payloads.size(),critical,withMedia,chapters,applicable,criticalBy,List.copyOf(errors));
    }
    static String impact(JsonNode before,JsonNode after){
        for(String k:List.of("applicableLicenses","criticalLicenses","isCritical","chapterId"))
            if(!Objects.equals(before.path(k),after.path(k)))return "POLICY";
        if(!Objects.equals(before.path("options"),after.path("options")))return "SCORING";
        return "EDITORIAL";
    }
    static List<String> changed(JsonNode before,JsonNode after){
        List<String> out=new ArrayList<>();
        for(String k:EDITABLE)if(!Objects.equals(before.path(k),after.path(k)))out.add(k);
        Collections.sort(out);return List.copyOf(out);
    }
}
