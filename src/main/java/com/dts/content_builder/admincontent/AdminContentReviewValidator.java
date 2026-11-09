package com.dts.content_builder.admincontent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.stereotype.Component;

/** Reuse the actual BE03 G2 structural rules at the final review boundary. */
@Component
public final class AdminContentReviewValidator {
    private final ObjectMapper mapper;
    public AdminContentReviewValidator(ObjectMapper mapper){this.mapper=mapper;}
    public List<String> errors(String kind,String frozenPayload){
        try {return AdminContentRules.validate(kind,mapper.readTree(frozenPayload));}
        catch(Exception ex){return List.of("INVALID_FROZEN_JSON");}
    }
}
