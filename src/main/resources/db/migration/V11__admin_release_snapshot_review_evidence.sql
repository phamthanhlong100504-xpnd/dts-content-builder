-- BE02 Stage 5B3A: freeze server-owned simulation snapshot for later independent review.
-- No learner bank writes, no release promotion, no content/media approval.
-- V9 and V10 are immutable and are not changed by this migration.
CREATE TABLE admin_release_snapshot_evidence (
    release_id UUID PRIMARY KEY REFERENCES admin_content_releases(release_id) ON DELETE RESTRICT,
    source_version_id UUID NOT NULL REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    source_revision BIGINT NOT NULL CHECK (source_revision > 0),
    release_type VARCHAR(40) NOT NULL CHECK (release_type = 'SIMULATION_BANK'),
    bank_version VARCHAR(128) NOT NULL,
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[0-9a-f]{64}$'),
    declared_manifest_sha256 CHAR(64) NOT NULL CHECK (declared_manifest_sha256 ~ '^[0-9a-f]{64}$'),
    snapshot JSONB NOT NULL,
    media_reference_count INTEGER NOT NULL CHECK (media_reference_count = 240),
    captured_by UUID NOT NULL,
    captured_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (jsonb_typeof(snapshot) = 'object')
);

-- No UPDATE or DELETE is permitted, including by future application code.
-- Content approvals must be separate append-only records tied to this exact digest.
CREATE FUNCTION protect_admin_release_snapshot_evidence() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_release_snapshot_evidence is append-only';
END $$;
CREATE TRIGGER trg_admin_release_snapshot_evidence_immutable
    BEFORE UPDATE OR DELETE ON admin_release_snapshot_evidence
    FOR EACH ROW EXECUTE FUNCTION protect_admin_release_snapshot_evidence();
