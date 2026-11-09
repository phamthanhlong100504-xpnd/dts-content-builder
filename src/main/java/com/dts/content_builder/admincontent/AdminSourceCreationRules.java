package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminSourceCreationModel.*;
import java.util.List;
import java.util.Set;

/** Deterministic, side-effect-free validation ahead of all admin source writes. */
final class AdminSourceCreationRules {
    private AdminSourceCreationRules() {}
    private static final Set<String> KINDS = Set.of("CUSTOM_QUESTION","CHAPTER","LEARNING_PROGRAM","TRAFFIC_SIGN","MEMORY_TIP");
    private static final Set<String> CATEGORIES = Set.of("cam","nguy_hiem","hieu_lenh","chi_dan","phu");
    private static final Set<String> LICENSES = Set.of("A1","A","B1","B","C1","C","D1","D2","D","BE","C1E","CE","D1E","D2E","DE");
    static String required(String v,String name,int max) {
        if(v==null || v.isBlank() || v.length()>max) throw AdminContentException.invalid(name+" must be nonblank and within "+max+" characters");
        return v.trim();
    }
    static String optional(String v,int max) {
        if(v!=null && v.length()>max) throw AdminContentException.invalid("Optional text too long");
        return v==null?"":v.trim();
    }
    static void validate(String kind,Request r) {
        if(!KINDS.contains(kind) || r==null) throw AdminContentException.invalid("Unknown content kind or request");
        required(r.title(),"title",255);
        if(r.proposedVersion()==null || !r.proposedVersion().matches("[A-Za-z0-9][A-Za-z0-9._-]{1,127}"))
            throw AdminContentException.invalid("New draft version required");
        switch(kind) {
            case "CHAPTER" -> { }
            case "LEARNING_PROGRAM" -> {
                if(r.code()!=null && !r.code().isBlank() && !r.code().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}"))
                    throw AdminContentException.invalid("Invalid program code");
                optional(r.description(),10000);
            }
            case "CUSTOM_QUESTION" -> {
                String type=r.contentType()==null?"SINGLE_CHOICE":r.contentType();
                if(!Set.of("SINGLE_CHOICE","TRUE_FALSE").contains(type)) throw AdminContentException.invalid("Invalid question type");
                List<Option> options=r.options();
                if(options==null || options.size()<2 || options.size()>4 || ("TRUE_FALSE".equals(type)&&options.size()!=2))
                    throw AdminContentException.invalid("Question requires 2-4 options");
                int correct=0;
                for(Option o:options) {
                    if(o==null) throw AdminContentException.invalid("Null question option");
                    required(o.content(),"option content",10000);
                    if(o.isCorrect()) correct++;
                }
                if(correct!=1) throw AdminContentException.invalid("Exactly one correct option required");
                optional(r.explanation(),10000);
            }
            case "MEMORY_TIP" -> {
                version(r.bankVersion());number(r.sourceNumber(),"sourceNumber");number(r.sortOrder(),"sortOrder");
                required(r.quickRule(),"quickRule",10000);required(r.explanation(),"explanation",10000);
            }
            case "TRAFFIC_SIGN" -> {
                version(r.bankVersion());number(r.sourceNumber(),"sourceNumber");
                required(r.code(),"code",32);required(r.categoryName(),"categoryName",100);
                required(r.meaning(),"meaning",10000);required(r.quickTip(),"quickTip",10000);
                required(r.imageFilename(),"imageFilename",255);
                if(!CATEGORIES.contains(r.category())) throw AdminContentException.invalid("Unknown sign category");
                if(r.applicableLicenses()==null || r.applicableLicenses().isEmpty() ||
                    !LICENSES.containsAll(r.applicableLicenses()) ||
                    r.applicableLicenses().size()!=Set.copyOf(r.applicableLicenses()).size())
                    throw AdminContentException.invalid("Invalid or duplicate license classes");
            }
        }
    }
    private static void number(Integer n,String name){if(n==null || n<1 || n>1000000)throw AdminContentException.invalid("Invalid "+name);}
    private static void version(String v){if(v==null || !v.matches("[A-Za-z0-9][A-Za-z0-9._-]{1,63}"))throw AdminContentException.invalid("Invalid content version");}
}
