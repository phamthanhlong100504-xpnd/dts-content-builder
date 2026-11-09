package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
@Component
public class SimulationSourceCatalog {
    public static final String SOURCE_SHA = "547efc412fe1689eb0b68e0052f05e98006c8b6fb320b5c6f38a6c80091bc75b";
    public static final String ASSET_SHA = "7a9c50687c087d25fb9677de9b68aebc772e8cba2ac59148be82ba27d3c247d7";
    private final ObjectMapper mapper;
    private final ObjectMapper canonical = new ObjectMapper();
    private final JsonNode scenarios;
    private final Map<String, Asset> assets = new HashMap<>();
    private final Source source;
    public SimulationSourceCatalog(ObjectMapper mapper) {
        this.mapper = mapper;
        try {
            byte[] content = resource("simulation-scenarios.json"), assetBytes = resource("asset-manifest-v2.json");
            if (!sha(content).equals(SOURCE_SHA) || !sha(assetBytes).equals(ASSET_SHA)) throw new IllegalStateException("Simulation source checksum differs");
            scenarios = mapper.readTree(content); JsonNode manifest = mapper.readTree(assetBytes);
            if (!scenarios.isArray() || scenarios.size() != 120 || manifest.path("assets").size() != 240
                    || !SOURCE_SHA.equals(manifest.path("contentSourceSha256").asText())) throw new IllegalStateException("Simulation source incomplete");
            for (JsonNode a : manifest.path("assets")) {
                Asset asset = mapper.treeToValue(a, Asset.class);
                if (assets.put(a.path("scenarioNumber").asInt() + ":" + a.path("type").asText(), asset) != null) throw new IllegalStateException("Duplicate simulation asset");
            }
            Map<Integer, Chapter> chapters = new TreeMap<>(); List<Timeline> timelines = new ArrayList<>();
            int[] counts = new int[7]; Set<Integer> numbers = new HashSet<>();
            for (JsonNode s : scenarios) {
                int n = s.path("scenario_number").asInt(), c = s.path("chapter_id").asInt();
                if (n < 1 || n > 120 || c < 1 || c > 6 || !numbers.add(n)) throw new IllegalStateException("Invalid simulation source identity");
                counts[c]++; chapters.put(c,new Chapter(c,s.path("chapter_name").asText(),0));
                Asset v = asset(n,"video"), t = asset(n,"thumbnail");
                if (!v.logicalPath().equals(s.path("video_path").asText()) || !t.logicalPath().equals(s.path("thumbnail_path").asText())
                        || !"avc1".equals(v.videoCodec()) || v.durationMs() == null || v.videoTrackDurationMs() == null)
                    throw new IllegalStateException("Simulation resource path or codec differs");
                Timeline tl = timeline(s.path("scoring_timeline")); timelines.add(tl);
                if (!(0 <= tl.t5StartMs() && tl.t5StartMs() < tl.t4StartMs() && tl.t4StartMs() < tl.t3StartMs()
                        && tl.t3StartMs() < tl.t2StartMs() && tl.t2StartMs() < tl.t1StartMs() && tl.t1StartMs() < tl.t0EndMs()
                        && tl.t0EndMs() <= Math.min(v.durationMs(),v.videoTrackDurationMs()))) throw new IllegalStateException("Scoring timeline exceeds video");
            }
            if (!Arrays.equals(counts,new int[]{0,29,14,20,10,17,30})) throw new IllegalStateException("Simulation chapter totals differ");
            List<Chapter> result = chapters.values().stream().map(c -> new Chapter(c.chapterId(),c.name(),counts[c.chapterId()])).toList();
            source = new Source("dts-simulation-120-video-v1",manifest.path("assetVersion").asText(),"scoring-" + sha(canonical.writeValueAsBytes(timelines)),SOURCE_SHA,ASSET_SHA,result,120,240);
        } catch (Exception e) { throw new IllegalStateException("Cannot load verified simulation source",e); }
    }
    private byte[] resource(String name) throws Exception {
        try (var in = new ClassPathResource("simulation-source/" + name).getInputStream()) {
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).replace("\r\n","\n").getBytes(StandardCharsets.UTF_8);
        }
    }
    private int ms(JsonNode n) { return n.decimalValue().movePointRight(3).intValueExact(); }
    private Timeline timeline(JsonNode n) { return new Timeline(ms(n.get("t5_start")),ms(n.get("t4_start")),ms(n.get("t3_start")),ms(n.get("t2_start")),ms(n.get("t1_start")),ms(n.get("t0_end"))); }
    public Source source() { return source; }
    public Asset asset(int number,String type) {
        Asset a = assets.get(number + ":" + type);
        if (a == null || a.sizeBytes() <= 0 || a.sizeBytes() > 1_073_741_824L || a.sha256() == null || !a.sha256().matches("[a-f0-9]{64}")) throw new IllegalStateException("Invalid simulation resource");
        return a;
    }
    public Snapshot snapshot(ImportRequest request) {
        if (request == null || request.bankVersion() == null || !request.bankVersion().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,95}")
                || Set.of("current","source","imports","resolve-media").contains(request.bankVersion())
                || request.bindings() == null || request.bindings().size() != 120) throw SimulationBankException.invalid("Bank version and 120 media bindings are required");
        Map<Integer,Binding> bindings = new TreeMap<>(); Set<UUID> ids = new HashSet<>();
        for (Binding b : request.bindings()) {
            if (b == null || b.scenarioNumber() < 1 || b.scenarioNumber() > 120 || b.videoMediaId() == null || b.thumbnailMediaId() == null
                    || bindings.put(b.scenarioNumber(),b) != null || !ids.add(b.videoMediaId()) || !ids.add(b.thumbnailMediaId()))
                throw SimulationBankException.invalid("Bindings need 120 unique scenario numbers and 240 distinct Media IDs");
        }
        List<Scenario> rows = new ArrayList<>();
        for (JsonNode s : scenarios) {
            int n = s.path("scenario_number").asInt(); Binding b = bindings.get(n);
            rows.add(new Scenario(UUID.nameUUIDFromBytes(("dts:simulation:scenario:" + n).getBytes(StandardCharsets.UTF_8)),n,
                    s.path("chapter_id").asInt(),s.path("title").asText(),asset(n,"video").durationMs(),b.videoMediaId(),b.thumbnailMediaId(),
                    s.path("hazard_sign").asText(),s.path("tip").asText(),timeline(s.path("scoring_timeline")),asset(n,"video"),asset(n,"thumbnail")));
        }
        try {
            String fingerprint = sha(canonical.writeValueAsBytes(List.of(SOURCE_SHA,ASSET_SHA,bindings.values())));
            return new Snapshot(request.bankVersion(),source.contentVersion(),source.assetVersion(),source.scoringVersion(),SOURCE_SHA,ASSET_SHA,fingerprint,source.chapters(),List.copyOf(rows));
        } catch (Exception e) { throw new IllegalStateException("Cannot fingerprint simulation bank"); }
    }
    public static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
}
