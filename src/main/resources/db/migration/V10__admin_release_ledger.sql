-- ADM02 Stage 4: release ledger foundation, independent of live learner content.
-- Never activate a release or mutate an existing bank during migration.
-- Requires ADM01 V9 approved revision metadata. Source payload validation comes later.
CREATE TABLE admin_content_releases (
    release_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    release_type VARCHAR(40) NOT NULL CHECK (release_type IN (
        'THEORY_QUESTION_BANK','TRAFFIC_SIGN_BANK','MEMORY_TIP_BANK',
        'PRACTICE_PRESET_BANK','SIMULATION_BANK','SIMULATION_EXAM_SETS','SIMULATION_GUIDE')),
    source_version_id UUID NOT NULL REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    source_revision BIGINT NOT NULL CHECK (source_revision > 0),
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    bank_version VARCHAR(128),
    policy_version VARCHAR(128),
    source_checksum CHAR(64),
    manifest_checksum CHAR(64),
    manifest_json JSONB,
    validation_status VARCHAR(20) NOT NULL DEFAULT 'NOT_STARTED'
        CHECK (validation_status IN ('NOT_STARTED','VALIDATING','PASSED','FAILED')),
    release_status VARCHAR(20) NOT NULL DEFAULT 'CREATED'
        CHECK (release_status IN ('CREATED','VALIDATING','READY','DISTRIBUTING',
                                 'ACTIVATING','ACTIVE','FAILED','RETIRED')),
    created_by UUID NOT NULL,
    approved_by UUID NOT NULL,
    published_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    published_at TIMESTAMPTZ,
    activated_at TIMESTAMPTZ,
    last_error_code VARCHAR(64),
    UNIQUE (release_type, source_version_id),
    CHECK ((source_checksum IS NULL OR source_checksum ~ '^[0-9a-fA-F]{64}$')
        AND (manifest_checksum IS NULL OR manifest_checksum ~ '^[0-9a-fA-F]{64}$')),
    CHECK (release_status <> 'ACTIVE' OR (activated_at IS NOT NULL AND manifest_checksum IS NOT NULL))
);
CREATE INDEX idx_admin_content_releases_recent ON admin_content_releases(created_at DESC,release_id DESC);
CREATE INDEX idx_admin_content_releases_status ON admin_content_releases(release_status, created_at DESC);

CREATE TABLE admin_release_consumers (
    release_id UUID NOT NULL REFERENCES admin_content_releases(release_id) ON DELETE RESTRICT,
    consumer VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PREPARING','PREPARED','ACTIVATING','ACTIVE','FAILED')),
    received_version VARCHAR(128),
    checksum_verified BOOLEAN NOT NULL DEFAULT FALSE,
    last_attempt_at TIMESTAMPTZ,
    last_error_code VARCHAR(64),
    synced_at TIMESTAMPTZ,
    PRIMARY KEY (release_id, consumer)
);

CREATE TABLE admin_release_audit (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    release_id UUID NOT NULL REFERENCES admin_content_releases(release_id) ON DELETE RESTRICT,
    actor_id UUID NOT NULL,
    action VARCHAR(32) NOT NULL,
    outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('SUCCESS','DENIED','FAILED')),
    reason_code VARCHAR(64),
    request_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_admin_release_audit_subject ON admin_release_audit(release_id,occurred_at DESC,audit_id DESC);
CREATE FUNCTION protect_admin_release_audit() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_release_audit is append-only';
END $$;
CREATE TRIGGER trg_admin_release_audit_immutable BEFORE UPDATE OR DELETE
    ON admin_release_audit FOR EACH ROW EXECUTE FUNCTION protect_admin_release_audit();

-- Only future guarded activation workflows may populate this table.
-- This migration does NOT insert or replace any active version.
CREATE TABLE admin_active_content_releases (
    release_type VARCHAR(40) PRIMARY KEY,
    release_id UUID NOT NULL REFERENCES admin_content_releases(release_id) ON DELETE RESTRICT,
    activated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
