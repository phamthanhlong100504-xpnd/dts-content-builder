package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import static com.dts.content_builder.guide.GuideModel.*;

/** Fixed GuideContent schema. No bank/scoring settings, identifiers, permissions or URLs are writable. */
@Component
public class GuideContent {
    public static final String POLICY="MOCK_EXAM_RELEASED_V1";
    private static final String UNAVAILABLE_POLICY="MOCK_EXAM_UNAVAILABLE_V1";
    private static final String UNAVAILABLE_NOTICE="Thi thử mô phỏng chưa được nghiệm thu. Hiện tại hãy dùng chế độ ôn tập theo chương.";
    @Value("${simulation.guide.mock-exams-released:true}") private boolean mockExamsReleased=true;
    public static final String NOTICE="Thi thử mô phỏng đã được phát hành: chọn đề ngẫu nhiên hoặc bộ đề có sẵn, mỗi lượt gồm 10 tình huống.";
    private static final Pattern UNSAFE=Pattern.compile("[<>\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]|(?:javascript|data):|https?://",Pattern.CASE_INSENSITIVE);
    private final JsonNode template;
    public GuideContent(ObjectMapper mapper) {
        try (var in=new ClassPathResource("simulation-guide/template-v1.json").getInputStream()) { template=mapper.readTree(in); }
        catch (IOException e) { throw new IllegalStateException("Guide template is unavailable"); }
    }
    public String policy() { return mockExamsReleased?POLICY:UNAVAILABLE_POLICY; }
    public MockExam mockExam() { return new MockExam(mockExamsReleased,mockExamsReleased?NOTICE:UNAVAILABLE_NOTICE); }
    public JsonNode template() {
        ObjectNode result=template.deepCopy();
        if (!mockExamsReleased) {
            ObjectNode exam=result.withObject("/comparison/exam");exam.put("badge","Chưa khả dụng");
            ObjectNode first=(ObjectNode)exam.path("items").get(0);first.put("title","Trạng thái triển khai");first.put("description",UNAVAILABLE_NOTICE);
            ObjectNode second=(ObjectNode)exam.path("items").get(1);second.put("title","Thông tin dự kiến");second.put("description","Hướng dẫn thi thử sẽ được cập nhật theo chức năng đã triển khai và nghiệm thu ở giai đoạn tiếp theo.");
        }
        return result;
    }
    public Save save(JsonNode request) {
        fields(request,Set.of("expectedRevision","schemaVersion","content"));
        long revision=revision(request.get("expectedRevision"));
        if (!request.path("schemaVersion").isIntegralNumber() || !request.path("schemaVersion").canConvertToInt() || request.path("schemaVersion").asInt()!=1) throw GuideException.invalid("schemaVersion must be 1");
        return new Save(revision,validate(request.get("content"),false));
    }
    public long publish(JsonNode request) { fields(request,Set.of("expectedRevision")); return revision(request.get("expectedRevision")); }
    private long revision(JsonNode node) {
        if (node==null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue()<1 || node.longValue()>9007199254740991L) throw GuideException.invalid("expectedRevision must be a positive safe integer");
        return node.longValue();
    }
    public JsonNode validate(JsonNode content,boolean complete) {
        int[] size={0};validateNode(content,template,"content",complete,size);
        if (size[0]>200000) throw GuideException.invalid("Guide text exceeds the document limit");
        return content.deepCopy();
    }
    private void fields(JsonNode node,Set<String> expected) {
        if (node==null || !node.isObject()) throw GuideException.invalid("Guide structure must be an object");
        var names=new HashSet<String>();node.fieldNames().forEachRemaining(names::add);
        if (!names.equals(expected)) throw GuideException.invalid("Missing or unsupported guide fields");
    }
    private void validateNode(JsonNode value,JsonNode shape,String path,boolean complete,int[] size) {
        if (shape.isObject()) {
            var names=new HashSet<String>();shape.fieldNames().forEachRemaining(names::add);fields(value,names);
            shape.fieldNames().forEachRemaining(k->validateNode(value.get(k),shape.get(k),path+"."+k,complete,size));
        } else if (shape.isArray()) {
            if (value==null || !value.isArray() || value.size()!=shape.size()) throw GuideException.invalid("Guide item count is invalid: "+path);
            for (int i=0;i<value.size();i++) validateNode(value.get(i),shape.get(i),path+"["+i+"]",complete,size);
        } else if (path.endsWith(".key")) {
            if (!shape.equals(value)) throw GuideException.invalid("Fixed guide item keys cannot be changed");
        } else text(value,path,complete,size);
    }
    private void text(JsonNode value,String path,boolean complete,int[] size) {
        if (value==null || !value.isTextual() || value.textValue().length()>12000 || UNSAFE.matcher(value.textValue()).find() || (complete&&value.textValue().codePoints().allMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c)))) throw GuideException.invalid("Invalid plain text: "+path);
        size[0]+=value.textValue().length();
    }
    /** Learner and saved-preview projection: release status comes from server policy, never editable prose. */
    public Revision display(Revision revision) {
        if (revision==null) return null;
        ObjectNode content=revision.content().deepCopy();
        content.withObject("/comparison").set("exam",template().path("comparison").path("exam").deepCopy());
        return new Revision(revision.pageKey(),revision.schemaVersion(),revision.revision(),revision.status(),content,
                revision.updatedAt(),revision.updatedBy(),revision.publishedAt(),revision.publishedBy(),SECTIONS);
    }
}
