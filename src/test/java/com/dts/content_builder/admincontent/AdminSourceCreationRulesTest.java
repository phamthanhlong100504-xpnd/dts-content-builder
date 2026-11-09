package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminSourceCreationModel.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdminSourceCreationRulesTest {
    private Request request(String kind) {
        return new Request("Nội dung thử nghiệm", "code-A", "Mô tả", "SINGLE_CHOICE",
            List.of(new Option("Đáp án A",true),new Option("Đáp án B",false)),
            "test-v2",12,12,"Quy tắc","Giải thích", "cam", "Biển cấm", "Ý nghĩa",
            "Ghi chú", "image.png", null,List.of("A1","B"),"admin-new-v2");
    }
    @Test void fiveTypesPermitValidDrafts(){
        for(String k:List.of("CUSTOM_QUESTION","CHAPTER","LEARNING_PROGRAM","TRAFFIC_SIGN","MEMORY_TIP"))
            assertDoesNotThrow(()->AdminSourceCreationRules.validate(k,request(k)));
    }
    @Test void rejectsUnknownAndEmptyTitle(){
        assertThrows(RuntimeException.class,()->AdminSourceCreationRules.validate("UNKNOWN",request("CHAPTER")));
        Request r=request("CHAPTER");
        assertThrows(RuntimeException.class,()->AdminSourceCreationRules.validate("CHAPTER",
            new Request("  ",r.code(),r.description(),r.contentType(),r.options(),r.bankVersion(),r.sourceNumber(),r.sortOrder(),r.quickRule(),r.explanation(),r.category(),r.categoryName(),r.meaning(),r.quickTip(),r.imageFilename(),r.mediaFileId(),r.applicableLicenses(),r.proposedVersion())));
    }
    @Test void rejectsAmbiguousCorrectOptions(){
        Request r=request("CUSTOM_QUESTION");
        assertThrows(RuntimeException.class,()->AdminSourceCreationRules.validate("CUSTOM_QUESTION",
            new Request(r.title(),r.code(),r.description(),r.contentType(),
             List.of(new Option("A",true),new Option("B",true)),r.bankVersion(),r.sourceNumber(),r.sortOrder(),r.quickRule(),r.explanation(),r.category(),r.categoryName(),r.meaning(),r.quickTip(),r.imageFilename(),r.mediaFileId(),r.applicableLicenses(),r.proposedVersion())));
    }
}
