-- BE02 Stage 5B3B: one durable independent human review decision per frozen snapshot.
-- Never change revision, snapshot, release status, publication or learner content.
-- A rejected candidate requires a NEW release/version for a later approval attempt.
CREATE TABLE admin_release_content_reviews (
    release_id UUID PRIMARY KEY REFERENCES admin_release_snapshot_evidence(release_id) ON DELETE RESTRICT,
    source_version_id UUID NOT NULL REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    source_revision BIGINT NOT NULL CHECK (source_revision > 0),
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[0-9a-f]{64}$'),
    decision VARCHAR(16) NOT NULL CHECK (decision IN ('APPROVED','REJECTED')),
    review_notes VARCHAR(1000) NOT NULL CHECK (length(btrim(review_notes)) BETWEEN 20 AND 1000),
    video_scoring_review_attested BOOLEAN NOT NULL DEFAULT FALSE,
    reviewed_by UUID NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (decision <> 'APPROVED' OR video_scoring_review_attested = TRUE)
);

-- Defense in depth: reject a conflicting or self-review insert even if a future API forgets.
CREATE FUNCTION guard_admin_release_content_review_insert() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    evidence_row admin_release_snapshot_evidence%ROWTYPE;
    release_row admin_content_releases%ROWTYPE;
    revision_row admin_content_revisions%ROWTYPE;
BEGIN
    SELECT * INTO STRICT evidence_row FROM admin_release_snapshot_evidence WHERE release_id = NEW.release_id;
    SELECT * INTO STRICT release_row FROM admin_content_releases WHERE release_id = NEW.release_id;
    SELECT * INTO STRICT revision_row FROM admin_content_revisions WHERE version_id = evidence_row.source_version_id;
    IF NEW.source_version_id IS DISTINCT FROM evidence_row.source_version_id
       OR NEW.source_revision IS DISTINCT FROM evidence_row.source_revision
       OR NEW.snapshot_sha256 IS DISTINCT FROM evidence_row.snapshot_sha256
       OR release_row.source_version_id IS DISTINCT FROM evidence_row.source_version_id
       OR release_row.source_revision IS DISTINCT FROM evidence_row.source_revision
       OR revision_row.revision IS DISTINCT FROM evidence_row.source_revision
       OR revision_row.status <> 'APPROVED'
       OR revision_row.approved_by IS NULL
       OR release_row.release_type <> 'SIMULATION_BANK'
       OR release_row.release_status NOT IN ('CREATED','FAILED')
       OR release_row.source_checksum IS NOT NULL OR release_row.manifest_checksum IS NOT NULL
    THEN
        RAISE EXCEPTION 'review evidence/source no longer matches approved revision';
    END IF;
    IF NEW.reviewed_by IN (evidence_row.captured_by, release_row.created_by,
         release_row.approved_by, revision_row.created_by, revision_row.updated_by,
         revision_row.approved_by)
       OR EXISTS (SELECT 1 FROM admin_revision_audit
           WHERE version_id = evidence_row.source_version_id AND actor_id = NEW.reviewed_by
             AND action IN ('CREATE','UPDATE','SUBMIT','APPROVE'))
    THEN
        RAISE EXCEPTION 'content reviewer must be independent of draft, submit, metadata approval and snapshot capture';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_content_review_guard BEFORE INSERT ON admin_release_content_reviews
    FOR EACH ROW EXECUTE FUNCTION guard_admin_release_content_review_insert();

CREATE FUNCTION protect_admin_release_content_review() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_release_content_reviews is append-only';
END $$;
CREATE TRIGGER trg_admin_content_review_immutable BEFORE UPDATE OR DELETE
    ON admin_release_content_reviews FOR EACH ROW EXECUTE FUNCTION protect_admin_release_content_review();
