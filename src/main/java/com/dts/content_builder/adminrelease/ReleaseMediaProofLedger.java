package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Recomputes Media proof coverage from the frozen server-side snapshot.
 * Only correctly bound, recent, byte-level SHA256 proofs count as verified.
 * This is NOT a consumer acknowledgement or permission to publish.
 */
@Component
public class ReleaseMediaProofLedger {
    public static final Duration MAX_AGE = Duration.ofHours(24);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public ReleaseMediaProofLedger(JdbcTemplate jdbc,ObjectMapper mapper) {
        this.jdbc=jdbc; this.mapper=mapper;
    }

    public record Coverage(int expected, int verified, int pending, boolean complete,
                           List<UUID> pendingIds) {}
    public record FrozenMedia(UUID id,String usage) {}
    private record Proof(UUID id,String usage,String snapshotSha,String mediaSha,
                         long size,Instant verifiedAt,Instant recordedAt) {}

    public Map<UUID,String> inventory(String frozenSnapshot) {
        if(frozenSnapshot==null || frozenSnapshot.length()>16*1024*1024)
            throw ReleaseException.incomplete();
        try {
            JsonNode root=mapper.readTree(frozenSnapshot);
            JsonNode scenarios=root.path("scenarios");
            if(!scenarios.isArray() || scenarios.size()!=120)
                throw ReleaseException.incomplete();
            Map<UUID,String> media=new LinkedHashMap<>();
            Set<Integer> numbers=new LinkedHashSet<>();
            for(JsonNode s:scenarios) {
                int number=s.path("scenarioNumber").asInt(-1);
                if(number<1 || number>120 || !numbers.add(number))
                    throw ReleaseException.incomplete();
                add(media,s.path("videoMediaId").asText(null),"SIMULATION_VIDEO");
                add(media,s.path("thumbnailMediaId").asText(null),"SIMULATION_THUMBNAIL");
            }
            if(media.size()!=240 || numbers.size()!=120) throw ReleaseException.incomplete();
            return Map.copyOf(media);
        } catch(ReleaseException e) {throw e;}
        catch(Exception e) {throw ReleaseException.incomplete();}
    }
    private static void add(Map<UUID,String> map,String id,String usage) {
        if(id==null) throw ReleaseException.incomplete();
        UUID media=UUID.fromString(id);
        if(map.putIfAbsent(media,usage)!=null) throw ReleaseException.incomplete();
    }

    public Coverage coverage(UUID releaseId,String snapshotSha,String frozenSnapshot) {
        Map<UUID,String> expected=inventory(frozenSnapshot);
        List<Proof> proofs=jdbc.query("""
            SELECT DISTINCT ON (media_id) media_id,media_usage,snapshot_sha256,verified_sha256,
                   verified_size_bytes,object_verified_at,recorded_at
              FROM admin_release_media_object_proofs WHERE release_id=?
             ORDER BY media_id,recorded_at DESC,proof_id DESC
            """,(r,i)->new Proof(r.getObject("media_id",UUID.class),r.getString("media_usage"),
            r.getString("snapshot_sha256"),r.getString("verified_sha256"),
            r.getLong("verified_size_bytes"),r.getTimestamp("object_verified_at").toInstant(),
            r.getTimestamp("recorded_at").toInstant()),releaseId);
        Map<UUID,Proof> newest=new LinkedHashMap<>();
        for(Proof proof:proofs) newest.put(proof.id(),proof);
        Instant now=Instant.now();
        List<UUID> pending=new ArrayList<>();
        for(var e:expected.entrySet()) {
            Proof p=newest.get(e.getKey());
            if(p==null || !e.getValue().equals(p.usage()) || !snapshotSha.equals(p.snapshotSha()) ||
               p.mediaSha()==null || !p.mediaSha().matches("[0-9a-f]{64}") || p.size()<12 ||
               p.verifiedAt().isAfter(now.plus(Duration.ofMinutes(5))) ||
               p.verifiedAt().isBefore(now.minus(MAX_AGE)) ||
               p.recordedAt().isBefore(p.verifiedAt().minus(Duration.ofMinutes(5))))
                pending.add(e.getKey());
        }
        return new Coverage(240,240-pending.size(),pending.size(),pending.isEmpty(),List.copyOf(pending));
    }
}
