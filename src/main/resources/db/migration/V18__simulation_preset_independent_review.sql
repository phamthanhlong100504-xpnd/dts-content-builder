-- BE05 publication gate: independent, checksum-bound decisions on edited preset versions.
-- Only a reviewed STAGED preset may replace an existing V1 logical set during a bank release.
-- No learner/content pointer, historical session, EXP or already-published row is changed.
CREATE TABLE admin_simulation_preset_reviews (
    draft_id UUID PRIMARY KEY REFERENCES admin_simulation_preset_drafts(draft_id) ON DELETE RESTRICT,
    bank_release_id UUID NOT NULL REFERENCES admin_content_releases(release_id) ON DELETE RESTRICT,
    preset_set_id UUID NOT NULL REFERENCES simulation_preset_sets(preset_set_id) ON DELETE RESTRICT,
    candidate_version_id UUID NOT NULL REFERENCES simulation_preset_versions(preset_version_id) ON DELETE RESTRICT,
    expected_revision BIGINT NOT NULL CHECK(expected_revision > 0),
    snapshot_sha256 CHAR(64) NOT NULL CHECK(snapshot_sha256 ~ '^[a-f0-9]{64}$'),
    candidate_manifest_sha256 CHAR(64) NOT NULL CHECK(candidate_manifest_sha256 ~ '^[a-f0-9]{64}$'),
    bank_version VARCHAR(96) NOT NULL REFERENCES simulation_banks(bank_version),
    decision VARCHAR(16) NOT NULL CHECK(decision IN ('APPROVED','REJECTED')),
    video_scoring_attested BOOLEAN NOT NULL DEFAULT FALSE,
    review_notes VARCHAR(1000) NOT NULL CHECK(length(btrim(review_notes)) BETWEEN 20 AND 1000),
    reviewed_by UUID NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK(decision <> 'APPROVED' OR video_scoring_attested),
    UNIQUE(bank_release_id,preset_set_id),
    UNIQUE(candidate_version_id)
);
CREATE INDEX ix_admin_sim_preset_reviews_release
    ON admin_simulation_preset_reviews(bank_release_id,decision,reviewed_at DESC);
CREATE FUNCTION protect_admin_simulation_preset_review() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Approved/rejected simulation preset reviews are append-only';
END $$;
CREATE TRIGGER trg_admin_simulation_preset_review_immutable
    BEFORE UPDATE OR DELETE ON admin_simulation_preset_reviews
    FOR EACH ROW EXECUTE FUNCTION protect_admin_simulation_preset_review();
