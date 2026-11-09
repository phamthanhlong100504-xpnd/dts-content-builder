-- Admin simulation version drafting; never edits V6/V8 published rows or historical attempts.
-- Runtime and historical bank/preset schemas remain unchanged until explicit activation.
CREATE TABLE admin_simulation_bank_drafts (
    draft_id UUID PRIMARY KEY,
    base_bank_version VARCHAR(96) NOT NULL REFERENCES simulation_banks(bank_version),
    target_bank_version VARCHAR(96) NOT NULL UNIQUE,
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','STAGED','ACTIVATED')),
    snapshot JSONB NOT NULL CHECK (jsonb_typeof(snapshot)='object'),
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[a-f0-9]{64}$'),
    created_by UUID NOT NULL,
    last_edited_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    staged_at TIMESTAMPTZ,
    activated_at TIMESTAMPTZ,
    CHECK ((status='DRAFT' AND staged_at IS NULL AND activated_at IS NULL)
        OR (status='STAGED' AND staged_at IS NOT NULL AND activated_at IS NULL)
        OR (status='ACTIVATED' AND staged_at IS NOT NULL AND activated_at IS NOT NULL))
);
CREATE INDEX ix_admin_sim_bank_drafts_state ON admin_simulation_bank_drafts(status,updated_at DESC);

CREATE TABLE admin_simulation_preset_drafts (
    draft_id UUID PRIMARY KEY,
    bank_draft_id UUID REFERENCES admin_simulation_bank_drafts(draft_id),
    preset_set_id UUID NOT NULL REFERENCES simulation_preset_sets(preset_set_id),
    source_version_id UUID NOT NULL REFERENCES simulation_preset_versions(preset_version_id),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','STAGED','ACTIVATED')),
    snapshot JSONB NOT NULL CHECK (jsonb_typeof(snapshot)='object'),
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[a-f0-9]{64}$'),
    created_by UUID NOT NULL,
    last_edited_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    staged_at TIMESTAMPTZ,
    activated_at TIMESTAMPTZ,
    CHECK ((status='DRAFT' AND staged_at IS NULL AND activated_at IS NULL)
        OR (status='STAGED' AND staged_at IS NOT NULL AND activated_at IS NULL)
        OR (status='ACTIVATED' AND staged_at IS NOT NULL AND activated_at IS NOT NULL))
);
CREATE INDEX ix_admin_sim_preset_drafts_bank ON admin_simulation_preset_drafts(bank_draft_id,status,updated_at DESC);

CREATE TABLE admin_simulation_draft_audit (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_id UUID NOT NULL,
    draft_type VARCHAR(12) NOT NULL CHECK (draft_type IN ('BANK','PRESET')),
    actor_id UUID NOT NULL,
    action VARCHAR(32) NOT NULL,
    revision BIGINT NOT NULL,
    snapshot_sha256 CHAR(64) NOT NULL CHECK (snapshot_sha256 ~ '^[a-f0-9]{64}$'),
    correlation_id VARCHAR(128),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_admin_sim_draft_audit_lookup ON admin_simulation_draft_audit(draft_type,draft_id,occurred_at DESC);
CREATE FUNCTION block_admin_simulation_audit_changes() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Simulation draft audit is append only';
END $$;
CREATE TRIGGER admin_sim_draft_audit_immutable BEFORE UPDATE OR DELETE ON admin_simulation_draft_audit
    FOR EACH ROW EXECUTE FUNCTION block_admin_simulation_audit_changes();

-- Protect once-staged content against app bugs, direct ORM updates and concurrent writers.
CREATE FUNCTION guard_admin_simulation_draft() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Simulation drafts cannot be deleted'; END IF;
    IF NEW.draft_id<>OLD.draft_id OR NEW.created_by<>OLD.created_by OR NEW.created_at<>OLD.created_at THEN
        RAISE EXCEPTION 'Simulation draft identity is immutable';
    END IF;
    IF TG_TABLE_NAME='admin_simulation_bank_drafts' THEN
        IF NEW.base_bank_version<>OLD.base_bank_version OR NEW.target_bank_version<>OLD.target_bank_version THEN
            RAISE EXCEPTION 'Simulation bank draft subject is immutable';
        END IF;
    ELSE
        IF NEW.bank_draft_id IS DISTINCT FROM OLD.bank_draft_id OR
           NEW.preset_set_id<>OLD.preset_set_id OR NEW.source_version_id<>OLD.source_version_id THEN
            RAISE EXCEPTION 'Simulation preset draft subject is immutable';
        END IF;
    END IF;
    IF OLD.status<>'DRAFT' THEN
        IF NEW.snapshot<>OLD.snapshot OR NEW.snapshot_sha256<>OLD.snapshot_sha256 OR
           NEW.revision<>OLD.revision OR NEW.last_edited_by<>OLD.last_edited_by THEN
            RAISE EXCEPTION 'Staged simulation content is immutable';
        END IF;
        IF NOT (NEW.status=OLD.status OR (OLD.status='STAGED' AND NEW.status='ACTIVATED')) THEN
            RAISE EXCEPTION 'Invalid simulation content lifecycle';
        END IF;
    ELSE
        IF NEW.status='DRAFT' AND NEW.revision<>OLD.revision+1 THEN
            RAISE EXCEPTION 'Simulation draft updates must increment revision';
        END IF;
        IF NEW.status NOT IN ('DRAFT','STAGED') THEN RAISE EXCEPTION 'Draft must be staged first'; END IF;
        IF NEW.status='STAGED' AND (NEW.revision<>OLD.revision OR NEW.snapshot<>OLD.snapshot OR
            NEW.snapshot_sha256<>OLD.snapshot_sha256) THEN
            RAISE EXCEPTION 'Staging cannot silently edit simulation content';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER admin_sim_bank_draft_guard BEFORE UPDATE OR DELETE ON admin_simulation_bank_drafts
    FOR EACH ROW EXECUTE FUNCTION guard_admin_simulation_draft();
CREATE TRIGGER admin_sim_preset_draft_guard BEFORE UPDATE OR DELETE ON admin_simulation_preset_drafts
    FOR EACH ROW EXECUTE FUNCTION guard_admin_simulation_draft();
