package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;

/** Only configured origins; no proxy discovery, redirects or forwarding of user credentials to storage. */
@Component
public class SimulationMediaClient {
    private final URI mediaOrigin,storageOrigin; private final ObjectMapper mapper;
    public SimulationMediaClient(ObjectMapper mapper,
            @Value("${simulation.media-origin:http://127.0.0.1:8080}") String media,
            @Value("${simulation.storage-origin:http://127.0.0.1:9000}") String storage) {
        this.mapper = mapper; this.mediaOrigin = origin(media); this.storageOrigin = origin(storage);
    }
    private URI origin(String value) {
        URI u = URI.create(value);
        if (!("http".equals(u.getScheme()) || "https".equals(u.getScheme())) || u.getHost() == null || u.getUserInfo() != null
                || u.getRawQuery() != null || u.getFragment() != null || !(u.getPath().isEmpty() || u.getPath().equals("/")))
            throw new IllegalArgumentException("Simulation origin must be an HTTP origin");
        return URI.create(u.getScheme() + "://" + u.getRawAuthority());
    }
    private HttpURLConnection open(URI url,String bearer,String range) throws IOException {
        HttpURLConnection c = (HttpURLConnection)url.toURL().openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false); c.setConnectTimeout(5000); c.setReadTimeout(60000); c.setRequestProperty("Accept-Encoding","identity");
        if (bearer != null) c.setRequestProperty("Authorization",bearer);
        if (range != null) c.setRequestProperty("Range",range); return c;
    }
    private JsonNode json(String path,String bearer) {
        if (bearer == null || !bearer.startsWith("Bearer ") || bearer.length() > 16384 || bearer.contains("\r") || bearer.contains("\n")) throw SimulationBankException.unavailable();
        HttpURLConnection c = null;
        try {
            c = open(mediaOrigin.resolve(path),bearer,null);
            if (c.getResponseCode() != 200) throw SimulationBankException.unavailable();
            try (var in = c.getInputStream()) {
                byte[] b = in.readNBytes(1_048_577); if (b.length > 1_048_576) throw SimulationBankException.unavailable();
                JsonNode value = mapper.readTree(b);
                if (value == null || !value.isObject()) throw SimulationBankException.unavailable();
                return value;
            }
        } catch (IOException | IllegalArgumentException e) { throw SimulationBankException.unavailable(); }
        finally { if (c != null) c.disconnect(); }
    }
    private void metadata(JsonNode n,UUID id,Asset a) {
        if (!(a.mimeType().startsWith("video/") ? "VIDEO" : "IMAGE").equals(n.path("mediaType").asText())
                || !id.toString().equals(n.path("mediaId").asText()) || !"PRIVATE".equals(n.path("visibility").asText())
                || !"READY".equals(n.path("status").asText()) || !a.fileName().equals(n.path("originalFilename").asText())
                || !a.mimeType().equals(n.path("mimeType").asText()) || !n.path("sizeBytes").isIntegralNumber()
                || n.path("sizeBytes").asLong(-1) < 0 || (n.path("sizeBytes").asLong() > 0 && n.path("sizeBytes").asLong() != a.sizeBytes()))
            throw SimulationBankException.conflict("Simulation Media metadata differs from verified asset");
    }
    private boolean loopback(String host) { return "localhost".equals(host) || "127.0.0.1".equals(host); }
    private int port(URI u) { return u.getPort() >= 0 ? u.getPort() : ("https".equals(u.getScheme()) ? 443 : 80); }
    private URI signed(String value) {
        try {
            URI u = URI.create(value);
            boolean host = storageOrigin.getHost().equalsIgnoreCase(u.getHost() == null ? "" : u.getHost()) || (loopback(storageOrigin.getHost()) && loopback(u.getHost()));
            if (!host || !storageOrigin.getScheme().equals(u.getScheme()) || port(u) != port(storageOrigin) || u.getUserInfo() != null
                    || u.getFragment() != null || u.getRawQuery() == null || !u.getRawQuery().contains("X-Amz-Signature=")
                    || !(u.getPath().startsWith("/media/") || u.getPath().startsWith("/media-private/"))) throw SimulationBankException.unavailable();
            return u;
        } catch (IllegalArgumentException e) { throw SimulationBankException.unavailable(); }
    }
    private boolean mimeMatches(HttpURLConnection c,Asset expected) {
        String type = c.getContentType();
        return type != null && expected.mimeType().equalsIgnoreCase(type.split(";",2)[0].trim());
    }
    public void verify(UUID id,Asset expected,String bearer) {
        JsonNode detail = json("/api/v1/media/" + id,bearer); metadata(detail,id,expected);
        URI url = signed(detail.path("url").asText()); HttpURLConnection c = null;
        try {
            c = open(url,null,"bytes=0-0");
            if (c.getResponseCode() != 206 || !("bytes 0-0/" + expected.sizeBytes()).equals(c.getHeaderField("Content-Range"))
                    || !mimeMatches(c,expected)) throw SimulationBankException.conflict("Simulation object Range contract differs");
            try (var in = c.getInputStream()) { if (in.readNBytes(2).length != 1) throw SimulationBankException.unavailable(); }
            c.disconnect();
            URI unsigned = URI.create(url.toString().substring(0,url.toString().indexOf('?')));
            c = open(unsigned,null,"bytes=0-0"); int denied = c.getResponseCode();
            if (denied != 401 && denied != 403 && denied != 404) throw SimulationBankException.conflict("Simulation object is readable without signature");
            c.disconnect(); c = open(url,null,null);
            if (c.getResponseCode() != 200 || !mimeMatches(c,expected)) throw SimulationBankException.unavailable();
            MessageDigest digest = MessageDigest.getInstance("SHA-256"); long total = 0;
            try (var in = c.getInputStream()) {
                byte[] buffer = new byte[65536]; int count;
                while ((count = in.read(buffer)) != -1) {
                    total += count; if (total > expected.sizeBytes()) throw SimulationBankException.conflict("Simulation object size differs");
                    digest.update(buffer,0,count);
                }
            }
            if (total != expected.sizeBytes() || !HexFormat.of().formatHex(digest.digest()).equals(expected.sha256()))
                throw SimulationBankException.conflict("Simulation object SHA-256 differs from verified asset");
        } catch (IOException | java.security.NoSuchAlgorithmException e) { throw SimulationBankException.unavailable(); }
        finally { if (c != null) c.disconnect(); }
    }
    public List<Binding> resolve(SimulationSourceCatalog source,String bearer) {
        Map<String,List<JsonNode>> groups = new HashMap<>(); Set<String> seen = new HashSet<>();
        for (String type : List.of("VIDEO","IMAGE")) {
            boolean done = false;
            for (int page = 0; page < 1000; page++) {
                JsonNode result = json("/api/v1/media?mediaType=" + type + "&visibility=PRIVATE&status=READY&page=" + page + "&size=100",bearer);
                JsonNode rows = result.path("content");
                if (!rows.isArray() || rows.size() > 100 || result.path("number").asInt(-1) != page || !result.path("last").isBoolean()) throw SimulationBankException.unavailable();
                for (JsonNode row : rows) {
                    if (!seen.add(row.path("mediaId").asText())) throw SimulationBankException.unavailable();
                    groups.computeIfAbsent(row.path("originalFilename").asText(),k -> new ArrayList<>()).add(row);
                }
                if (result.path("last").asBoolean()) { done = true; break; }
                if (rows.isEmpty()) throw SimulationBankException.unavailable();
            }
            if (!done) throw SimulationBankException.unavailable();
        }
        List<Binding> bindings = new ArrayList<>();
        for (int n = 1; n <= 120; n++) bindings.add(new Binding(n,choose(source.asset(n,"video"),groups,bearer),choose(source.asset(n,"thumbnail"),groups,bearer)));
        return List.copyOf(bindings);
    }
    UUID choose(Asset asset,Map<String,List<JsonNode>> groups,String bearer) {
        List<JsonNode> candidates = new ArrayList<>(groups.getOrDefault(asset.fileName(),List.of()));
        candidates.sort(Comparator.comparing(n -> n.path("mediaId").asText()));
        for (JsonNode n : candidates) {
            if (!asset.mimeType().equals(n.path("mimeType").asText()) || (n.path("sizeBytes").asLong(-1) > 0 && n.path("sizeBytes").asLong() != asset.sizeBytes())) continue;
            try {
                UUID id = UUID.fromString(n.path("mediaId").asText()); metadata(n,id,asset); verify(id,asset,bearer); return id;
            } catch (SimulationBankException e) { if (e.status() != 409) throw e; }
            catch (IllegalArgumentException e) { throw SimulationBankException.unavailable(); }
        }
        throw SimulationBankException.conflict("Missing exact READY PRIVATE asset: " + asset.fileName());
    }
    public void verify(Snapshot snapshot,String bearer) {
        for (Scenario s : snapshot.scenarios()) { verify(s.videoMediaId(),s.video(),bearer); verify(s.thumbnailMediaId(),s.thumbnail(),bearer); }
    }
}
