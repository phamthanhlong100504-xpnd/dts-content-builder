-- ADM03 G1: Independent OFFICIAL_BANK draft workspace. The published questions,
-- question_options, chapters and their versioned learner contracts are not changed.
CREATE TABLE admin_theory_bank_drafts (
    draft_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_bank_version VARCHAR(128) NOT NULL,
    target_bank_version VARCHAR(128) NOT NULL UNIQUE,
    source_sha256 CHAR(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','IN_REVIEW','APPROVED','ARCHIVED')),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    validated_revision BIGINT,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (target_bank_version <> source_bank_version),
    CHECK (validated_revision IS NULL OR validated_revision <= revision)
);
CREATE TABLE admin_theory_bank_draft_questions (
    draft_id UUID NOT NULL REFERENCES admin_theory_bank_drafts(draft_id) ON DELETE RESTRICT,
    source_question_id INTEGER NOT NULL CHECK (source_question_id BETWEEN 1 AND 600),
    question_id UUID NOT NULL,
    source_payload JSONB NOT NULL CHECK (jsonb_typeof(source_payload)='object'),
    payload JSONB NOT NULL CHECK (jsonb_typeof(payload)='object'),
    row_revision BIGINT NOT NULL DEFAULT 1 CHECK (row_revision > 0),
    change_impact VARCHAR(16) NOT NULL DEFAULT 'NONE' CHECK (change_impact IN ('NONE','EDITORIAL','SCORING','POLICY')),
    updated_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (draft_id, source_question_id),
    UNIQUE (draft_id, question_id)
);
CREATE TABLE admin_theory_bank_draft_audit (
    audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_id UUID NOT NULL REFERENCES admin_theory_bank_drafts(draft_id) ON DELETE RESTRICT,
    source_question_id INTEGER,
    actor_id UUID NOT NULL,
    action VARCHAR(24) NOT NULL CHECK (action IN ('CLONE','PATCH','VALIDATE')),
    bank_revision BIGINT NOT NULL,
    row_revision BIGINT,
    reason VARCHAR(500),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_admin_theory_draft_audit ON admin_theory_bank_draft_audit(draft_id,occurred_at DESC);
CREATE FUNCTION admin_theory_audit_append_only() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'theory bank draft audit is append-only';
END $$;
CREATE TRIGGER trg_admin_theory_audit_append_only BEFORE UPDATE OR DELETE
    ON admin_theory_bank_draft_audit FOR EACH ROW EXECUTE FUNCTION admin_theory_audit_append_only();
CREATE FUNCTION admin_theory_question_guard() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'cannot delete a source question from a bank draft'; END IF;
    IF NEW.draft_id<>OLD.draft_id OR NEW.source_question_id<>OLD.source_question_id OR
       NEW.question_id<>OLD.question_id OR NEW.source_payload<>OLD.source_payload THEN
        RAISE EXCEPTION 'source question identity and original snapshot are immutable';
    END IF;
    IF (SELECT status FROM admin_theory_bank_drafts WHERE draft_id=NEW.draft_id) <> 'DRAFT' THEN
        RAISE EXCEPTION 'cannot edit a non-DRAFT bank';
    END IF;
    IF NEW.row_revision <> OLD.row_revision+1 THEN
        RAISE EXCEPTION 'row_revision must increment once';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_theory_question_guard BEFORE UPDATE OR DELETE
    ON admin_theory_bank_draft_questions FOR EACH ROW EXECUTE FUNCTION admin_theory_question_guard();
-- Preserve every published OFFICIAL_BANK V1 row against the legacy generic CRUD API.
-- This is deliberately limited to PUBLISHED question-bank rows, not CUSTOM drafts.
CREATE FUNCTION admin_theory_protect_published_question() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' AND NEW.status='PUBLISHED' AND
       COALESCE(NEW.metadata->>'bankVersion','') LIKE 'dts-2026-600-%' THEN
       RAISE EXCEPTION 'published official questions can only be created by the reviewed release workflow';
    END IF;
    IF TG_OP IN ('UPDATE','DELETE') AND OLD.status='PUBLISHED' AND
       COALESCE(OLD.metadata->>'bankVersion','') LIKE 'dts-2026-600-%' THEN
       RAISE EXCEPTION 'published official bank question is immutable';
    END IF;
    IF TG_OP='UPDATE' AND NEW.status='PUBLISHED' AND
       COALESCE(NEW.metadata->>'bankVersion','') LIKE 'dts-2026-600-%' THEN
       RAISE EXCEPTION 'cannot promote official bank records outside the reviewed release workflow';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_theory_protect_published_question BEFORE INSERT OR UPDATE OR DELETE
    ON questions FOR EACH ROW EXECUTE FUNCTION admin_theory_protect_published_question();
CREATE FUNCTION admin_theory_protect_published_option() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE target_question UUID;
BEGIN
    IF TG_OP='DELETE' THEN target_question:=OLD.question_id;
    ELSE target_question:=NEW.question_id;
    END IF;
    IF EXISTS (
        SELECT 1 FROM questions q WHERE q.id=target_question
          AND q.status='PUBLISHED' AND COALESCE(q.metadata->>'bankVersion','') LIKE 'dts-2026-600-%'
    ) THEN
        RAISE EXCEPTION 'published official bank option is immutable';
    END IF;
    IF TG_OP='UPDATE' AND OLD.question_id IS DISTINCT FROM NEW.question_id AND EXISTS (
        SELECT 1 FROM questions q WHERE q.id=OLD.question_id AND q.status='PUBLISHED'
          AND COALESCE(q.metadata->>'bankVersion','') LIKE 'dts-2026-600-%'
    ) THEN
        RAISE EXCEPTION 'cannot reassign an official bank option';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_theory_protect_published_option BEFORE INSERT OR UPDATE OR DELETE
    ON question_options FOR EACH ROW EXECUTE FUNCTION admin_theory_protect_published_option();
