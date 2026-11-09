-- BE02 grouped release verification: append-only byte proofs bound to frozen review snapshot.
-- A proof is NOT publication, activation, deletion eligibility or consumer acknowledgement.
-- No existing student/source/media tables are updated by this migration.
CREATE TABLE admin_release_media_object_proofs (
    proof_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    release_id UUID NOT NULL REFERENCES admin_release_snapshot_evidence(release_id) ON DELETE RESTRICT,
    media_id UUID NOT NULL,
    media_usage VARCHAR(24) NOT NULL CHECK (media_usage IN ('SIMULATION_VIDEO','SIMULATION_THUMBNAIL')),
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[0-9a-f]{64}$'),
    verified_sha256 CHAR(64) NOT NULL CHECK (verified_sha256 ~ '^[0-9a-f]{64}$'),
    verified_size_bytes BIGINT NOT NULL CHECK (verified_size_bytes > 11),
    object_verified_at TIMESTAMPTZ NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    checked_by UUID NOT NULL,
    CHECK (object_verified_at <= recorded_at + interval '5 minutes')
);
CREATE INDEX idx_admin_media_proofs_release_media_time
    ON admin_release_media_object_proofs(release_id,media_id,recorded_at DESC,proof_id DESC);

CREATE FUNCTION protect_admin_release_media_object_proofs() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_release_media_object_proofs is append-only';
END $$;
CREATE TRIGGER trg_admin_release_media_object_proofs_immutable
    BEFORE UPDATE OR DELETE ON admin_release_media_object_proofs
    FOR EACH ROW EXECUTE FUNCTION protect_admin_release_media_object_proofs();

-- Reject a proof for a different frozen digest, an unapproved content decision,
-- or a Media ID/usage absent from the server-frozen snapshot. No client asset list is trusted.
CREATE FUNCTION guard_admin_release_media_object_proof_insert() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    e admin_release_snapshot_evidence%ROWTYPE;
    review_row admin_release_content_reviews%ROWTYPE;
    scenario JSONB;
    matches INTEGER := 0;
BEGIN
    SELECT * INTO STRICT e FROM admin_release_snapshot_evidence WHERE release_id=NEW.release_id;
    SELECT * INTO STRICT review_row FROM admin_release_content_reviews WHERE release_id=NEW.release_id;
    IF e.snapshot_sha256 IS DISTINCT FROM NEW.snapshot_sha256
       OR review_row.snapshot_sha256 IS DISTINCT FROM e.snapshot_sha256
       OR review_row.source_version_id IS DISTINCT FROM e.source_version_id
       OR review_row.source_revision IS DISTINCT FROM e.source_revision
       OR review_row.decision <> 'APPROVED'
       OR NOT review_row.video_scoring_review_attested
    THEN
        RAISE EXCEPTION 'media proof is not bound to independently approved snapshot';
    END IF;
    FOR scenario IN SELECT value FROM jsonb_array_elements(e.snapshot->'scenarios') LOOP
        IF NEW.media_usage='SIMULATION_VIDEO' AND scenario->>'videoMediaId'=NEW.media_id::text THEN
            matches := matches+1;
        ELSIF NEW.media_usage='SIMULATION_THUMBNAIL' AND scenario->>'thumbnailMediaId'=NEW.media_id::text THEN
            matches := matches+1;
        END IF;
    END LOOP;
    IF matches <> 1 THEN RAISE EXCEPTION 'media id or usage does not match approved snapshot'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_release_media_object_proof_insert
    BEFORE INSERT ON admin_release_media_object_proofs
    FOR EACH ROW EXECUTE FUNCTION guard_admin_release_media_object_proof_insert();
