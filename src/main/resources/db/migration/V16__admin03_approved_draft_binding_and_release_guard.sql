-- BE03 G3: freeze the actual reviewed editorial payload before BE01 metadata approval.
-- No learner tables / published bank tables / Practice tables are written by this migration.
CREATE TABLE admin03_review_bindings (
    binding_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    content_kind VARCHAR(32) NOT NULL CHECK (content_kind IN
        ('OFFICIAL_BANK','CUSTOM_QUESTION','CHAPTER','LEARNING_PROGRAM','TRAFFIC_SIGN','MEMORY_TIP')),
    draft_id UUID NOT NULL,
    source_revision BIGINT NOT NULL CHECK(source_revision > 0),
    revision_id UUID NOT NULL UNIQUE REFERENCES admin_content_revisions(version_id) ON DELETE RESTRICT,
    metadata_revision BIGINT NOT NULL CHECK(metadata_revision > 0),
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    frozen_sha256 CHAR(64) NOT NULL CHECK(frozen_sha256 ~ '^[0-9a-f]{64}$'),
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(content_kind,draft_id)
);
CREATE INDEX idx_admin03_review_bindings_subject
    ON admin03_review_bindings(resource_type,resource_id,created_at DESC);
CREATE FUNCTION admin03_immutable_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'BE03 source/revision binding is immutable';
END $$;
CREATE TRIGGER trg_admin03_review_binding_immutable
 BEFORE UPDATE OR DELETE ON admin03_review_bindings
 FOR EACH ROW EXECUTE FUNCTION admin03_immutable_binding();

CREATE TABLE admin03_workflow_audit (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    binding_id UUID NOT NULL REFERENCES admin03_review_bindings(binding_id) ON DELETE RESTRICT,
    actor_id UUID NOT NULL,
    action VARCHAR(32) NOT NULL CHECK(action IN ('FREEZE_SUBMIT')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER trg_admin03_workflow_audit_immutable
 BEFORE UPDATE OR DELETE ON admin03_workflow_audit
 FOR EACH ROW EXECUTE FUNCTION admin03_immutable_binding();

-- V14 already guards UPDATE/DELETE of individual draft questions; V16 also
-- seals the parent state and rejects INSERT into an already-frozen bank.
CREATE FUNCTION admin03_theory_header_freeze_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN
        RAISE EXCEPTION 'Reviewed theory drafts cannot be deleted';
    END IF;
    IF OLD.status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Frozen theory bank cannot be reopened or modified';
    END IF;
    IF NEW.draft_id IS DISTINCT FROM OLD.draft_id OR
       NEW.source_bank_version IS DISTINCT FROM OLD.source_bank_version OR
       NEW.target_bank_version IS DISTINCT FROM OLD.target_bank_version OR
       NEW.source_sha256 IS DISTINCT FROM OLD.source_sha256 OR
       NEW.created_by IS DISTINCT FROM OLD.created_by OR
       NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Theory draft origin cannot change';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin03_theory_header_freeze_guard
 BEFORE UPDATE OR DELETE ON admin_theory_bank_drafts
 FOR EACH ROW EXECUTE FUNCTION admin03_theory_header_freeze_guard();
CREATE FUNCTION admin03_theory_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT status FROM admin_theory_bank_drafts WHERE draft_id=NEW.draft_id) IS DISTINCT FROM 'DRAFT' THEN
        RAISE EXCEPTION 'Cannot insert into a frozen theory bank';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin03_theory_insert_guard
 BEFORE INSERT ON admin_theory_bank_draft_questions
 FOR EACH ROW EXECUTE FUNCTION admin03_theory_insert_guard();

-- BE02 V10 ledger is metadata only for theory/traffic-sign/memory-tip content.
-- Prohibit creating unverifiable release intents and advancing those releases to
-- READY/ACTIVE without a separately reviewed, implemented Practice consumer path.
-- SIMULATION_BANK, presets and simulation guide are unchanged by this trigger.
CREATE FUNCTION admin03_release_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE n BIGINT;
BEGIN
    IF NEW.release_type NOT IN ('THEORY_QUESTION_BANK','TRAFFIC_SIGN_BANK','MEMORY_TIP_BANK') THEN
        RETURN NEW;
    END IF;
    -- BE03 has no complete-bank aggregate release contract for the 221 signs or 12 tips.
    IF NEW.release_type IN ('TRAFFIC_SIGN_BANK','MEMORY_TIP_BANK') THEN
        RAISE EXCEPTION 'BE03 release blocked: full sign/tip bank manifest and consumer are not implemented';
    END IF;
    IF NEW.release_status NOT IN ('CREATED','FAILED') THEN
        RAISE EXCEPTION 'BE03 release blocked: Practice version preparation/ACK and activation unavailable';
    END IF;
    SELECT COUNT(*) INTO n FROM admin03_review_bindings b
       JOIN admin_content_revisions v ON v.version_id=b.revision_id
       JOIN admin_theory_bank_drafts d ON d.draft_id=b.draft_id
       WHERE b.revision_id=NEW.source_version_id
         AND b.content_kind='OFFICIAL_BANK'
         AND b.resource_type='questions'
         AND b.resource_id=NEW.resource_id
         AND b.resource_id=d.target_bank_version
         AND b.resource_type=NEW.resource_type
         AND b.source_revision=d.revision
         AND d.status='IN_REVIEW'
         AND v.status='APPROVED' AND v.approved_by IS NOT NULL
         AND v.revision=NEW.source_revision AND v.revision=b.metadata_revision
         AND v.resource_type=b.resource_type AND v.resource_id=b.resource_id;
    IF n <> 1 THEN
        RAISE EXCEPTION 'BE03 release blocked: approved source-bound draft required';
    END IF;
    -- This is an intent record, not proof that consumer preparation has occurred.
    IF NEW.activated_at IS NOT NULL OR NEW.published_at IS NOT NULL OR
       NEW.source_checksum IS NOT NULL OR NEW.manifest_checksum IS NOT NULL THEN
        RAISE EXCEPTION 'BE03 release blocked: activation/proofs must use implemented consumer flow';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin03_release_guard
 BEFORE INSERT OR UPDATE ON admin_content_releases
 FOR EACH ROW EXECUTE FUNCTION admin03_release_guard();
