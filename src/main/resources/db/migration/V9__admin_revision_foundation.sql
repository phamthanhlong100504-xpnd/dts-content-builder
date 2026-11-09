-- ADM01: isolated version/approval foundation. No changes to published bank, guide, simulation,
-- learner sessions, scores, EXP, or original Content Builder entities.
CREATE TABLE admin_content_revisions (
    version_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    version_number BIGINT NOT NULL CHECK (version_number > 0),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision BETWEEN 1 AND 9007199254740991),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','PUBLISHED','ARCHIVED')),
    change_impact VARCHAR(16) NOT NULL CHECK (change_impact IN ('EDITORIAL','SCORING','POLICY')),
    source_version_id UUID REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    title VARCHAR(200) NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    note TEXT NOT NULL DEFAULT '',
    validation_revision BIGINT,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    approved_by UUID,
    approved_at TIMESTAMPTZ,
    published_by UUID,
    published_at TIMESTAMPTZ,
    UNIQUE(resource_type, resource_id, version_number),
    CHECK (length(trim(resource_type)) > 0 AND length(trim(resource_id)) > 0),
    CHECK (validation_revision IS NULL OR validation_revision <= revision)
);
CREATE INDEX idx_admin_content_revisions_lookup
    ON admin_content_revisions(resource_type, resource_id, version_number DESC);
CREATE INDEX idx_admin_content_revisions_status
    ON admin_content_revisions(status, updated_at DESC);

CREATE TABLE admin_revision_audit (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id UUID NOT NULL,
    action VARCHAR(32) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    version_id UUID NOT NULL REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    reason VARCHAR(500),
    request_id VARCHAR(128),
    result VARCHAR(16) NOT NULL CHECK (result IN ('SUCCESS','DENIED','FAILED'))
);
CREATE INDEX idx_admin_revision_audit_time ON admin_revision_audit(occurred_at DESC);
CREATE INDEX idx_admin_revision_audit_subject ON admin_revision_audit(resource_type,resource_id,occurred_at DESC);
CREATE FUNCTION protect_admin_revision_audit() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_revision_audit is append-only';
END $$;
CREATE TRIGGER trg_admin_revision_audit_immutable
    BEFORE UPDATE OR DELETE ON admin_revision_audit
    FOR EACH ROW EXECUTE FUNCTION protect_admin_revision_audit();
