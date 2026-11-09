package com.dts.content_builder.admincontent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

final class AdminContentRules {
    private static final Map<String,String> RESOURCES=Map.of(
      "CUSTOM_QUESTION","questions","CHAPTER","chapters","LEARNING_PROGRAM","learning-programs",
      "TRAFFIC_SIGN","traffic-signs","MEMORY_TIP","memory-tips");
    private static final Map<String,Set<String>> EDITABLE=Map.of(
      "CUSTOM_QUESTION",Set.of("content","explanations","options","type","mediaFileIds"),
      "CHAPTER",Set.of("title","blocks"),
      "LEARNING_PROGRAM",Set.of("title","description","blocks"),
      "TRAFFIC_SIGN",Set.of("name","category","categoryName","meaning","quickTip","sourceImage","mediaFileId","applicableLicenses"),
      "MEMORY_TIP",Set.of("title","quickRule","explanation","sortOrder"));
    private AdminContentRules(){}
    static String resource(String kind){String resource=RESOURCES.get(kind);if(resource==null)throw AdminContentException.invalid("Unknown kind");return resource;}
    static void assertChange(String kind,JsonNode changes){
        resource(kind);
        if(changes==null || !changes.isObject() || changes.isEmpty())throw AdminContentException.invalid("Nonempty changes object required");
        var it=changes.fieldNames();while(it.hasNext()){
            String key=it.next(); if(!EDITABLE.get(kind).contains(key))throw AdminContentException.invalid("Protected or unsupported field: "+key);
        }
    }
    static ObjectNode merged(String kind,JsonNode original,JsonNode changes){
        assertChange(kind,changes);
        if(original==null || !original.isObject())throw AdminContentException.invalid("Original payload missing");
        ObjectNode copy=(ObjectNode)original.deepCopy(); changes.fields().forEachRemaining(e->copy.set(e.getKey(),e.getValue()));
        if(copy.toString().length()>1048576)throw AdminContentException.invalid("Draft payload too large");
        return copy;
    }
    static List<String> validate(String kind,JsonNode p){
        resource(kind);List<String> e=new ArrayList<>();
        if(p==null || !p.isObject()){e.add("MISSING_PAYLOAD");return e;}
        switch(kind){
            case "CUSTOM_QUESTION" -> {
                nonblank(e,p,"content");String type=p.path("type").asText("");
                if(!Set.of("SINGLE_CHOICE","TRUE_FALSE").contains(type))e.add("QUESTION_TYPE_NOT_SUPPORTED_BY_LEARNER");
                JsonNode options=p.path("options");if(!options.isArray() || options.size()<2)e.add("INVALID_OPTIONS");
                else {int correct=0;Set<Integer> order=new HashSet<>();for(JsonNode opt:options){
                    if(opt.path("isCorrect").asBoolean(false))correct++;
                    if(opt.path("content").asText("").isBlank())e.add("BLANK_OPTION");
                    if(!order.add(opt.path("sortOrder").asInt(-1)))e.add("DUPLICATE_SORT_ORDER");
                }if(correct!=1)e.add("REQUIRES_ONE_CORRECT_OPTION");if("TRUE_FALSE".equals(type)&&options.size()!=2)e.add("TRUE_FALSE_REQUIRES_TWO_OPTIONS");}
            }
            case "CHAPTER","LEARNING_PROGRAM" -> {
                nonblank(e,p,"title");JsonNode blocks=p.path("blocks");
                if(!blocks.isArray())e.add("MISSING_STRUCTURE_BLOCKS");
                else {Set<String> ids=new HashSet<>();for(JsonNode b:blocks){String id=b.path("id").asText("");
                    if(id.isBlank()||!ids.add(id))e.add("DUPLICATE_OR_MISSING_BLOCK_ID");
                    if(b.path("sortOrder").asInt(-1)<0)e.add("INVALID_BLOCK_ORDER");}}
            }
            case "TRAFFIC_SIGN" -> {
                nonblank(e,p,"code");nonblank(e,p,"name");nonblank(e,p,"meaning");nonblank(e,p,"quickTip");
                if(!Set.of("cam","nguy_hiem","hieu_lenh","chi_dan","phu").contains(p.path("category").asText("")))e.add("INVALID_SIGN_CATEGORY");
                if(!p.path("applicableLicenses").isArray()||p.path("applicableLicenses").isEmpty())e.add("MISSING_LICENSES");
                if(p.path("mediaFileId").isNull() || p.path("mediaFileId").asText("").isBlank())e.add("MEDIA_NOT_ATTACHED");
            }
            case "MEMORY_TIP" -> {
                nonblank(e,p,"title");nonblank(e,p,"quickRule");nonblank(e,p,"explanation");
                if(p.path("sortOrder").asInt(0)<1)e.add("INVALID_SORT_ORDER");
            }
        }
        return List.copyOf(new LinkedHashSet<>(e));
    }
    private static void nonblank(List<String> e,JsonNode p,String key){if(p.path(key).asText("").isBlank())e.add("REQUIRED_"+key.toUpperCase(Locale.ROOT));}
}
