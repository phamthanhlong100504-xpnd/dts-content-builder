package com.dts.content_builder.adminmedia;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * BE02 reference discovery, limited to references owned by Content Builder.
 * This is NOT a deletion-eligibility oracle. Historical exam/session references
 * owned by other services are not present in this read model.
 */
@Service
public class AdminMediaReferenceService {
    static final int MAX_PER_SOURCE = 1000;
    private final JdbcTemplate jdbc;

    public AdminMediaReferenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static void requireAuthorizedAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() ||
                auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())) ||
                auth.getAuthorities().stream().noneMatch(a -> "PERM_media:read".equals(a.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "MEDIA_REFERENCE_READ_FORBIDDEN");
        }
    }

    /**
     * Deliberately never sets verified=true or canRetire=true. In particular,
     * zero local references does not mean the media is unused by Practice/Examination.
     */
    @Transactional(readOnly = true)
    public ReferenceReport inspect(UUID mediaId) {
        requireAuthorizedAdmin();
        List<ReferenceItem> found = new ArrayList<>();
        boolean truncated = false;
        truncated |= add(found, jdbc.query("""
            SELECT q.id::text AS resource_id,
                   NULLIF(q.metadata->>'bankVersion', '') AS version_id,
                   q.status::text AS reference_status
              FROM questions q
             WHERE q.deleted_at IS NULL
               AND jsonb_typeof(q.media_file_ids) = 'array'
               AND jsonb_exists(q.media_file_ids, ?)
             ORDER BY q.id
             LIMIT 1001
            """, (rs, row) -> new ReferenceItem("questions", rs.getString("resource_id"),
                rs.getString("version_id"), "QUESTION_MEDIA", rs.getString("reference_status")),
                mediaId.toString()));
        truncated |= add(found, jdbc.query("""
            SELECT t.id::text AS resource_id,
                   t.content_version AS version_id,
                   t.status::text AS reference_status
              FROM traffic_signs t
             WHERE t.deleted_at IS NULL AND t.media_file_id = ?
             ORDER BY t.id
             LIMIT 1001
            """, (rs, row) -> new ReferenceItem("traffic-signs", rs.getString("resource_id"),
                rs.getString("version_id"), "TRAFFIC_SIGN_IMAGE", rs.getString("reference_status")),
                mediaId));
        truncated |= add(found, jdbc.query("""
            SELECT s.scenario_id::text AS resource_id,
                   s.bank_version AS version_id,
                   b.status::text AS reference_status
              FROM simulation_scenarios s
              JOIN simulation_banks b ON b.bank_version = s.bank_version
             WHERE s.video_media_id = ?
             ORDER BY s.bank_version, s.scenario_id
             LIMIT 1001
            """, (rs, row) -> new ReferenceItem("simulation-scenarios", rs.getString("resource_id"),
                rs.getString("version_id"), "SIMULATION_VIDEO", rs.getString("reference_status")),
                mediaId));
        truncated |= add(found, jdbc.query("""
            SELECT s.scenario_id::text AS resource_id,
                   s.bank_version AS version_id,
                   b.status::text AS reference_status
              FROM simulation_scenarios s
              JOIN simulation_banks b ON b.bank_version = s.bank_version
             WHERE s.thumbnail_media_id = ?
             ORDER BY s.bank_version, s.scenario_id
             LIMIT 1001
            """, (rs, row) -> new ReferenceItem("simulation-scenarios", rs.getString("resource_id"),
                rs.getString("version_id"), "SIMULATION_THUMBNAIL", rs.getString("reference_status")),
                mediaId));
        // Draft snapshots can retain Media even when the source row is replaced later.
        // Count each draft at most once; both the immutable source and editable draft
        // JSON are inspected. These are LOCAL references only, not a retire grant.
        truncated |= add(found, jdbc.query("""
            SELECT d.draft_id::text AS resource_id,
                   d.proposed_version AS version_id,
                   d.state::text AS reference_status
              FROM admin_editor_drafts d
             WHERE (d.content_kind='TRAFFIC_SIGN' AND
                    (d.draft_payload->>'mediaFileId' = ? OR
                     d.source_payload->>'mediaFileId' = ?))
                OR (d.content_kind='CUSTOM_QUESTION' AND
                    ((jsonb_typeof(d.draft_payload->'mediaFileIds')='array' AND
                      jsonb_exists(d.draft_payload->'mediaFileIds', ?)) OR
                     (jsonb_typeof(d.source_payload->'mediaFileIds')='array' AND
                      jsonb_exists(d.source_payload->'mediaFileIds', ?))))
             ORDER BY d.draft_id
             LIMIT 1001
            """, (rs, row) -> new ReferenceItem("editor-drafts", rs.getString("resource_id"),
                rs.getString("version_id"), "EDITOR_DRAFT_MEDIA", rs.getString("reference_status")),
                mediaId.toString(), mediaId.toString(), mediaId.toString(), mediaId.toString()));
        return new ReferenceReport(mediaId, "CONTENT_BUILDER", false,
            "HISTORICAL_CONSUMER_REFERENCES_NOT_VERIFIED", found.size(), truncated,
            false, List.copyOf(found));
    }

    private static boolean add(List<ReferenceItem> result, List<ReferenceItem> source) {
        int included = Math.min(source.size(), MAX_PER_SOURCE);
        result.addAll(source.subList(0, included));
        return source.size() > MAX_PER_SOURCE;
    }

    public record ReferenceItem(String resourceType, String resourceId, String versionId,
                                String usageType, String referenceStatus) {}
    public record ReferenceReport(UUID mediaId, String source, boolean verified,
                                  String reasonCode, int knownReferenceCount,
                                  boolean truncated, boolean canRetire,
                                  List<ReferenceItem> references) {}
}
