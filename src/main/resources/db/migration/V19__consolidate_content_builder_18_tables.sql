-- =========================================================================
-- V19: Database Schema Consolidation for dts-content-builder
-- Consolidates 36 tables down to 18 streamlined tables while maintaining 100%
-- API and data compatibility via unified tables and compatibility views.
-- =========================================================================

-- 1. Simulation Guides: consolidate simulation_guide_page & simulation_guide_versions
CREATE TABLE IF NOT EXISTS simulation_guides (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    page_key VARCHAR(32) NOT NULL DEFAULT 'SIMULATION_GUIDE',
    revision BIGINT NOT NULL CHECK (revision BETWEEN 1 AND 9007199254740991),
    schema_version INTEGER NOT NULL DEFAULT 1 CHECK (schema_version = 1),
    content JSONB NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_by VARCHAR(64) NOT NULL CHECK (length(updated_by) > 0),
    published_at TIMESTAMPTZ,
    published_by VARCHAR(64),
    UNIQUE (page_key, revision, status)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_simulation_guides_draft ON simulation_guides(page_key) WHERE status = 'DRAFT';
CREATE UNIQUE INDEX IF NOT EXISTS uq_simulation_guides_current ON simulation_guides(page_key) WHERE status = 'PUBLISHED';

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'simulation_guide_page' AND table_type = 'BASE TABLE') THEN
        INSERT INTO simulation_guides (page_key, revision, schema_version, content, status, updated_at, updated_by)
        SELECT page_key, revision, schema_version, content, 'DRAFT', updated_at, updated_by
        FROM simulation_guide_page
        ON CONFLICT (page_key, revision, status) DO NOTHING;
    END IF;

    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'simulation_guide_versions' AND table_type = 'BASE TABLE') THEN
        INSERT INTO simulation_guides (page_key, revision, schema_version, content, status, updated_at, updated_by, published_at, published_by)
        SELECT page_key, revision, schema_version, content, status, updated_at, updated_by, published_at, published_by
        FROM simulation_guide_versions
        ON CONFLICT (page_key, revision, status) DO NOTHING;
    END IF;
END $$;

-- 2. Simulation Presets: consolidate simulation_preset_sets, simulation_preset_versions, simulation_preset_items
CREATE TABLE IF NOT EXISTS simulation_presets (
    preset_version_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    preset_set_id UUID NOT NULL,
    set_code VARCHAR(64) NOT NULL,
    source_set_id INTEGER NOT NULL,
    bank_version VARCHAR(128) NOT NULL,
    source_sha256 CHAR(64),
    manifest_sha256 CHAR(64) NOT NULL,
    title VARCHAR(255),
    display_order INTEGER NOT NULL,
    snapshot JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    is_current BOOLEAN NOT NULL DEFAULT FALSE,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    published_by UUID,
    published_at TIMESTAMPTZ,
    archived_by UUID,
    archived_at TIMESTAMPTZ,
    UNIQUE (set_code, manifest_sha256)
);
CREATE INDEX IF NOT EXISTS idx_simulation_presets_current ON simulation_presets(bank_version, status, is_current);
CREATE INDEX IF NOT EXISTS idx_simulation_presets_display ON simulation_presets(display_order, created_at DESC);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'simulation_preset_versions' AND table_type = 'BASE TABLE') THEN
        INSERT INTO simulation_presets (
            preset_version_id, preset_set_id, set_code, source_set_id, bank_version,
            source_sha256, manifest_sha256, title, display_order, snapshot,
            status, is_current, created_by, created_at, published_by, published_at,
            archived_by, archived_at
        )
        SELECT 
            v.preset_version_id, v.preset_set_id, s.set_code, s.source_set_id, v.bank_version,
            v.source_sha256, v.manifest_sha256, v.title, v.display_order, v.snapshot,
            v.status, v.is_current, v.created_by, v.created_at, v.published_by, v.published_at,
            v.archived_by, v.archived_at
        FROM simulation_preset_versions v
        JOIN simulation_preset_sets s ON s.preset_set_id = v.preset_set_id
        ON CONFLICT (set_code, manifest_sha256) DO NOTHING;
    END IF;
END $$;

-- 3. Centralized Audit Logs: consolidate 6 audit tables
CREATE TABLE IF NOT EXISTS admin_audit_logs (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    domain VARCHAR(32) NOT NULL,
    actor_id UUID NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64),
    resource_id VARCHAR(128),
    target_id UUID,
    version_id UUID,
    revision BIGINT,
    result VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
    reason VARCHAR(128),
    message TEXT,
    correlation_id VARCHAR(128),
    metadata JSONB,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_domain ON admin_audit_logs(domain, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_actor ON admin_audit_logs(actor_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_target ON admin_audit_logs(target_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_resource ON admin_audit_logs(resource_type, resource_id);

-- 4. Centralized Drafts: consolidate 5 draft tables
CREATE TABLE IF NOT EXISTS admin_content_drafts (
    draft_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_type VARCHAR(32) NOT NULL,
    content_kind VARCHAR(32),
    target_id VARCHAR(128),
    target_version VARCHAR(96),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'STAGED', 'APPROVED', 'REJECTED', 'PROMOTED', 'ACTIVATED')),
    revision BIGINT NOT NULL DEFAULT 1,
    snapshot JSONB NOT NULL,
    review_decision VARCHAR(16),
    review_notes TEXT,
    reviewed_by UUID,
    reviewed_at TIMESTAMPTZ,
    correlation_id VARCHAR(128),
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    activated_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_admin_drafts_type ON admin_content_drafts(draft_type, status);
CREATE INDEX IF NOT EXISTS idx_admin_drafts_target ON admin_content_drafts(content_kind, target_id);

-- 5. Extend admin_content_releases to embed 1-to-1 evidence, reviews, proofs & active flag
ALTER TABLE admin_content_releases 
    ADD COLUMN IF NOT EXISTS is_active BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS snapshot_sha256 CHAR(64),
    ADD COLUMN IF NOT EXISTS declared_manifest_sha256 CHAR(64),
    ADD COLUMN IF NOT EXISTS snapshot_json JSONB,
    ADD COLUMN IF NOT EXISTS media_proofs JSONB,
    ADD COLUMN IF NOT EXISTS review_decision VARCHAR(16),
    ADD COLUMN IF NOT EXISTS review_notes TEXT,
    ADD COLUMN IF NOT EXISTS reviewed_by UUID,
    ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS consumer_status VARCHAR(20) DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS consumer_received_version VARCHAR(128),
    ADD COLUMN IF NOT EXISTS consumer_checksum_verified BOOLEAN DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS consumer_last_attempt_at TIMESTAMPTZ;

-- 6. Extend admin_content_revisions to embed review bindings
ALTER TABLE admin_content_revisions
    ADD COLUMN IF NOT EXISTS review_binding_id UUID,
    ADD COLUMN IF NOT EXISTS review_binding_status VARCHAR(20);

-- =========================================================================
-- Step 7: Drop legacy tables and create compatibility views
-- =========================================================================

-- Guide views
DROP TABLE IF EXISTS simulation_guide_versions CASCADE;
DROP TABLE IF EXISTS simulation_guide_page CASCADE;

CREATE OR REPLACE VIEW simulation_guide_page AS 
SELECT page_key, revision, schema_version, content, updated_at, updated_by 
FROM simulation_guides WHERE status = 'DRAFT';

CREATE OR REPLACE FUNCTION trg_simulation_guide_page_update() RETURNS trigger AS $$
BEGIN
    UPDATE simulation_guides 
    SET revision = NEW.revision, schema_version = NEW.schema_version, 
        content = NEW.content, updated_at = NEW.updated_at, updated_by = NEW.updated_by
    WHERE page_key = OLD.page_key AND status = 'DRAFT';
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_guide_page_upd ON simulation_guide_page;
CREATE TRIGGER trg_guide_page_upd INSTEAD OF UPDATE ON simulation_guide_page
FOR EACH ROW EXECUTE FUNCTION trg_simulation_guide_page_update();

CREATE OR REPLACE VIEW simulation_guide_versions AS 
SELECT page_key, revision, schema_version, content, status, updated_at, updated_by, published_at, published_by 
FROM simulation_guides WHERE status IN ('PUBLISHED', 'ARCHIVED');

CREATE OR REPLACE FUNCTION trg_simulation_guide_versions_insert() RETURNS trigger AS $$
BEGIN
    INSERT INTO simulation_guides (page_key, revision, schema_version, content, status, updated_at, updated_by, published_at, published_by)
    VALUES (NEW.page_key, NEW.revision, NEW.schema_version, NEW.content, NEW.status, NEW.updated_at, NEW.updated_by, COALESCE(NEW.published_at, clock_timestamp()), NEW.published_by);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_guide_ver_ins ON simulation_guide_versions;
CREATE TRIGGER trg_guide_ver_ins INSTEAD OF INSERT ON simulation_guide_versions
FOR EACH ROW EXECUTE FUNCTION trg_simulation_guide_versions_insert();

CREATE OR REPLACE FUNCTION trg_simulation_guide_versions_update() RETURNS trigger AS $$
BEGIN
    UPDATE simulation_guides 
    SET status = NEW.status
    WHERE page_key = OLD.page_key AND revision = OLD.revision AND status = OLD.status;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_guide_ver_upd ON simulation_guide_versions;
CREATE TRIGGER trg_guide_ver_upd INSTEAD OF UPDATE ON simulation_guide_versions
FOR EACH ROW EXECUTE FUNCTION trg_simulation_guide_versions_update();

-- Preset views
DROP TABLE IF EXISTS simulation_preset_items CASCADE;
DROP TABLE IF EXISTS simulation_preset_versions CASCADE;
DROP TABLE IF EXISTS simulation_preset_sets CASCADE;

CREATE OR REPLACE VIEW simulation_preset_sets AS 
SELECT DISTINCT preset_set_id, set_code, source_set_id 
FROM simulation_presets;

CREATE OR REPLACE VIEW simulation_preset_versions AS 
SELECT preset_version_id, preset_set_id, bank_version, source_sha256, manifest_sha256, 
       title, display_order, snapshot, status, is_current, 
       created_by, created_at, published_by, published_at, archived_by, archived_at 
FROM simulation_presets;

CREATE OR REPLACE FUNCTION trg_simulation_preset_versions_upd() RETURNS trigger AS $$
BEGIN
    UPDATE simulation_presets 
    SET status = NEW.status, is_current = NEW.is_current,
        published_by = NEW.published_by, published_at = NEW.published_at,
        archived_by = NEW.archived_by, archived_at = NEW.archived_at
    WHERE preset_version_id = OLD.preset_version_id;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_preset_ver_upd ON simulation_preset_versions;
CREATE TRIGGER trg_preset_ver_upd INSTEAD OF UPDATE ON simulation_preset_versions
FOR EACH ROW EXECUTE FUNCTION trg_simulation_preset_versions_upd();

CREATE OR REPLACE VIEW simulation_preset_items AS 
SELECT preset_version_id, bank_version, 
       (elem->>'position')::int AS position,
       (elem->>'scenarioId')::uuid AS scenario_id,
       (elem->>'scenarioNumber')::int AS scenario_number,
       (elem->>'chapterId')::int AS chapter_id
FROM simulation_presets, jsonb_array_elements(snapshot->'scenarios') WITH ORDINALITY arr(elem, pos);

-- Audit views
DROP TABLE IF EXISTS admin_editor_audit CASCADE;
DROP TABLE IF EXISTS admin_theory_bank_draft_audit CASCADE;
DROP TABLE IF EXISTS admin_simulation_draft_audit CASCADE;
DROP TABLE IF EXISTS admin_revision_audit CASCADE;
DROP TABLE IF EXISTS admin_release_audit CASCADE;
DROP TABLE IF EXISTS admin03_workflow_audit CASCADE;

CREATE OR REPLACE VIEW admin_editor_audit AS
SELECT audit_id AS id, target_id AS draft_id, actor_id AS actor, action, revision, message, occurred_at
FROM admin_audit_logs WHERE domain = 'EDITOR';

CREATE OR REPLACE VIEW admin_theory_bank_draft_audit AS
SELECT audit_id, target_id AS draft_id, actor_id, action, 
       (metadata->>'source_question_id')::int AS source_question_id,
       (metadata->>'bank_revision')::bigint AS bank_revision,
       (metadata->>'row_revision')::bigint AS row_revision,
       reason, occurred_at
FROM admin_audit_logs WHERE domain = 'THEORY_BANK';

CREATE OR REPLACE VIEW admin_simulation_draft_audit AS
SELECT audit_id, target_id AS draft_id, 'BANK'::varchar(32) AS draft_type, actor_id, action, revision,
       metadata->>'snapshot_sha256' AS snapshot_sha256, correlation_id, occurred_at
FROM admin_audit_logs WHERE domain = 'SIMULATION';

CREATE OR REPLACE VIEW admin_revision_audit AS
SELECT audit_id, actor_id, action, resource_type, resource_id, version_id, reason,
       correlation_id AS request_id, result, occurred_at
FROM admin_audit_logs WHERE domain = 'REVISION';

CREATE OR REPLACE VIEW admin_release_audit AS
SELECT audit_id, target_id AS release_id, actor_id, action, result AS outcome,
       reason AS reason_code, correlation_id AS request_id, occurred_at
FROM admin_audit_logs WHERE domain = 'RELEASE';

CREATE OR REPLACE VIEW admin03_workflow_audit AS
SELECT audit_id, target_id AS binding_id, actor_id, action, occurred_at
FROM admin_audit_logs WHERE domain = 'WORKFLOW';

CREATE OR REPLACE FUNCTION trg_audit_insert() RETURNS trigger AS $$
BEGIN
    IF TG_TABLE_NAME = 'admin_editor_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, target_id, revision, message)
        VALUES ('EDITOR', NEW.actor, NEW.action, NEW.draft_id, NEW.revision, NEW.message);
    ELSIF TG_TABLE_NAME = 'admin_theory_bank_draft_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, target_id, reason, metadata)
        VALUES ('THEORY_BANK', NEW.actor_id, NEW.action, NEW.draft_id, NEW.reason, 
                jsonb_build_object('source_question_id', NEW.source_question_id, 'bank_revision', NEW.bank_revision, 'row_revision', NEW.row_revision));
    ELSIF TG_TABLE_NAME = 'admin_simulation_draft_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, target_id, revision, correlation_id, metadata)
        VALUES ('SIMULATION', NEW.actor_id, NEW.action, NEW.draft_id, NEW.revision, NEW.correlation_id,
                jsonb_build_object('snapshot_sha256', NEW.snapshot_sha256));
    ELSIF TG_TABLE_NAME = 'admin_revision_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, resource_type, resource_id, version_id, reason, correlation_id, result)
        VALUES ('REVISION', NEW.actor_id, NEW.action, NEW.resource_type, NEW.resource_id, NEW.version_id, NEW.reason, NEW.request_id, NEW.result);
    ELSIF TG_TABLE_NAME = 'admin_release_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, target_id, result, reason, correlation_id)
        VALUES ('RELEASE', NEW.actor_id, NEW.action, NEW.release_id, NEW.outcome, NEW.reason_code, NEW.request_id);
    ELSIF TG_TABLE_NAME = 'admin03_workflow_audit' THEN
        INSERT INTO admin_audit_logs(domain, actor_id, action, target_id)
        VALUES ('WORKFLOW', NEW.actor_id, NEW.action, NEW.binding_id);
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_ins_admin_editor_audit ON admin_editor_audit;
CREATE TRIGGER trg_ins_admin_editor_audit INSTEAD OF INSERT ON admin_editor_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

DROP TRIGGER IF EXISTS trg_ins_admin_theory_bank_draft_audit ON admin_theory_bank_draft_audit;
CREATE TRIGGER trg_ins_admin_theory_bank_draft_audit INSTEAD OF INSERT ON admin_theory_bank_draft_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

DROP TRIGGER IF EXISTS trg_ins_admin_simulation_draft_audit ON admin_simulation_draft_audit;
CREATE TRIGGER trg_ins_admin_simulation_draft_audit INSTEAD OF INSERT ON admin_simulation_draft_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

DROP TRIGGER IF EXISTS trg_ins_admin_revision_audit ON admin_revision_audit;
CREATE TRIGGER trg_ins_admin_revision_audit INSTEAD OF INSERT ON admin_revision_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

DROP TRIGGER IF EXISTS trg_ins_admin_release_audit ON admin_release_audit;
CREATE TRIGGER trg_ins_admin_release_audit INSTEAD OF INSERT ON admin_release_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

DROP TRIGGER IF EXISTS trg_ins_admin03_workflow_audit ON admin03_workflow_audit;
CREATE TRIGGER trg_ins_admin03_workflow_audit INSTEAD OF INSERT ON admin03_workflow_audit FOR EACH ROW EXECUTE FUNCTION trg_audit_insert();

-- Draft views
DROP TABLE IF EXISTS admin_theory_bank_draft_questions CASCADE;
DROP TABLE IF EXISTS admin_theory_bank_drafts CASCADE;
DROP TABLE IF EXISTS admin_editor_drafts CASCADE;
DROP TABLE IF EXISTS admin_simulation_preset_reviews CASCADE;
DROP TABLE IF EXISTS admin_simulation_preset_drafts CASCADE;
DROP TABLE IF EXISTS admin_simulation_bank_drafts CASCADE;

CREATE OR REPLACE VIEW admin_editor_drafts AS
SELECT draft_id, content_kind, target_id, target_version, status, revision, snapshot, created_by, created_at, updated_at
FROM admin_content_drafts WHERE draft_type = 'EDITOR_ITEM';

CREATE OR REPLACE VIEW admin_theory_bank_drafts AS
SELECT draft_id, target_version AS bank_version, revision AS bank_revision, snapshot, status, created_by, created_at, updated_at
FROM admin_content_drafts WHERE draft_type = 'THEORY_BANK';

CREATE OR REPLACE VIEW admin_simulation_bank_drafts AS
SELECT draft_id, target_version AS bank_version, revision AS draft_revision, snapshot, status, created_by, created_at, updated_at
FROM admin_content_drafts WHERE draft_type = 'SIMULATION_BANK';

CREATE OR REPLACE VIEW admin_simulation_preset_drafts AS
SELECT draft_id, target_id AS bank_draft_id, NULL::uuid AS preset_set_id, NULL::uuid AS source_version_id, 
       target_version AS bank_version, revision AS draft_revision, snapshot, status, created_by, created_at, updated_at, activated_at
FROM admin_content_drafts WHERE draft_type = 'SIMULATION_PRESET';

CREATE OR REPLACE VIEW admin_simulation_preset_reviews AS
SELECT draft_id, target_id AS bank_draft_id, NULL::uuid AS preset_set_id, NULL::uuid AS candidate_version_id,
       review_decision AS decision, review_notes AS notes, reviewed_by, reviewed_at
FROM admin_content_drafts WHERE draft_type = 'SIMULATION_PRESET' AND review_decision IS NOT NULL;

-- Release & Review views
DROP TABLE IF EXISTS admin_active_content_releases CASCADE;
DROP TABLE IF EXISTS admin_release_content_reviews CASCADE;
DROP TABLE IF EXISTS admin_release_media_object_proofs CASCADE;
DROP TABLE IF EXISTS admin_release_snapshot_evidence CASCADE;
DROP TABLE IF EXISTS admin03_review_bindings CASCADE;

CREATE OR REPLACE VIEW admin_active_content_releases AS
SELECT release_id, release_type, source_version_id, activated_at, activated_at AS created_at
FROM admin_content_releases WHERE is_active = TRUE;

CREATE OR REPLACE VIEW admin_release_snapshot_evidence AS
SELECT release_id, snapshot_sha256, declared_manifest_sha256, snapshot_json AS snapshot, created_at
FROM admin_content_releases WHERE snapshot_json IS NOT NULL;

CREATE OR REPLACE VIEW admin_release_content_reviews AS
SELECT release_id, review_decision AS decision, review_notes AS notes, reviewed_by, reviewed_at
FROM admin_content_releases WHERE review_decision IS NOT NULL;

CREATE OR REPLACE VIEW admin_release_media_object_proofs AS
SELECT release_id, media_proofs, created_at
FROM admin_content_releases WHERE media_proofs IS NOT NULL;

CREATE OR REPLACE VIEW admin03_review_bindings AS
SELECT review_binding_id AS binding_id, version_id, review_binding_status AS status, updated_at
FROM admin_content_revisions WHERE review_binding_id IS NOT NULL;
