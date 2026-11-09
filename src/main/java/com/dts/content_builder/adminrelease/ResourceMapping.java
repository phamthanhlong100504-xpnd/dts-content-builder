package com.dts.content_builder.adminrelease;

import java.util.Map;
import java.util.Set;

/** Server-defined mapping; clients cannot invent a consumer or source resource type. */
final class ResourceMapping {
    private ResourceMapping() {}
    static final Map<String,String> TYPES=Map.of(
        "THEORY_QUESTION_BANK", "questions",
        "TRAFFIC_SIGN_BANK", "traffic-signs",
        "MEMORY_TIP_BANK", "memory-tips",
        "PRACTICE_PRESET_BANK", "practice-exam-sets",
        "SIMULATION_BANK", "simulation-scenarios",
        "SIMULATION_EXAM_SETS", "simulation-exam-sets",
        "SIMULATION_GUIDE", "simulation-guide"
    );
    static final Set<String> CONSUMER_TYPES=Set.of(
        "THEORY_QUESTION_BANK","TRAFFIC_SIGN_BANK","MEMORY_TIP_BANK",
        "PRACTICE_PRESET_BANK","SIMULATION_BANK","SIMULATION_EXAM_SETS");
    static String resource(String type) {
        if (type==null || !TYPES.containsKey(type)) throw ReleaseException.invalid("Unsupported releaseType");
        return TYPES.get(type);
    }
    static boolean isSupportedResource(String type) {return TYPES.containsValue(type);}
    static boolean needsPractice(String type) {return CONSUMER_TYPES.contains(type);}
}
