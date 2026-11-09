-- BE03 G2: protected editorial copies. Published learner tables remain untouched.
CREATE TABLE admin_editor_drafts (
    draft_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    content_kind VARCHAR(32) NOT NULL CHECK (content_kind IN
       ('CUSTOM_QUESTION','CHAPTER','LEARNING_PROGRAM','TRAFFIC_SIGN','MEMORY_TIP')),
    source_id UUID NOT NULL,
    source_status VARCHAR(32) NOT NULL,
    source_payload JSONB NOT NULL CHECK (jsonb_typeof(source_payload)='object'),
    draft_payload JSONB NOT NULL CHECK (jsonb_typeof(draft_payload)='object'),
    proposed_version VARCHAR(128) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT','IN_REVIEW','ARCHIVED')),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision>0),
    last_validated_revision BIGINT,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(content_kind,source_id,proposed_version),
    CHECK (last_validated_revision IS NULL OR last_validated_revision<=revision)
);
CREATE INDEX idx_admin_editor_drafts_kind ON admin_editor_drafts(content_kind,state,updated_at DESC);
CREATE TABLE admin_editor_audit (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_id UUID NOT NULL REFERENCES admin_editor_drafts(draft_id) ON DELETE RESTRICT,
    actor UUID NOT NULL,
    action VARCHAR(20) NOT NULL CHECK(action IN ('CLONE','PATCH','VALIDATE')),
    revision BIGINT NOT NULL,
    message VARCHAR(500),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_admin_editor_audit_draft ON admin_editor_audit(draft_id,occurred_at DESC);
CREATE FUNCTION admin_editor_audit_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Admin editor audit is append-only'; END $$;
CREATE TRIGGER trg_admin_editor_audit_immutable BEFORE UPDATE OR DELETE ON admin_editor_audit
 FOR EACH ROW EXECUTE FUNCTION admin_editor_audit_immutable();
CREATE FUNCTION admin_editor_draft_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Admin editor drafts cannot be deleted'; END IF;
 IF OLD.state<>'DRAFT' THEN RAISE EXCEPTION 'Only DRAFT content can be edited'; END IF;
 IF NEW.draft_id IS DISTINCT FROM OLD.draft_id OR NEW.content_kind IS DISTINCT FROM OLD.content_kind
  OR NEW.source_id IS DISTINCT FROM OLD.source_id OR NEW.source_status IS DISTINCT FROM OLD.source_status
  OR NEW.source_payload IS DISTINCT FROM OLD.source_payload OR NEW.proposed_version IS DISTINCT FROM OLD.proposed_version
  OR NEW.created_by IS DISTINCT FROM OLD.created_by OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
  RAISE EXCEPTION 'Admin draft origin is immutable';
 END IF;
 IF NEW.revision<>OLD.revision+1 THEN RAISE EXCEPTION 'Admin draft revision must advance by one'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_admin_editor_draft_guard BEFORE UPDATE OR DELETE ON admin_editor_drafts
 FOR EACH ROW EXECUTE FUNCTION admin_editor_draft_guard();
-- Protect existing published content against generic legacy UPDATE/DELETE, including soft-delete.
-- Do not prevent reads, DRAFT writes, or trusted reference seed inserts.
CREATE FUNCTION admin_editor_published_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF OLD.status='PUBLISHED' THEN
   RAISE EXCEPTION 'Published learner content is immutable; use reviewed versioned release';
 END IF;
 IF TG_OP='UPDATE' AND NEW.status='PUBLISHED' THEN
   RAISE EXCEPTION 'Direct promotion to published content is forbidden';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_adm03_guard_questions BEFORE UPDATE OR DELETE ON questions
 FOR EACH ROW EXECUTE FUNCTION admin_editor_published_guard();
CREATE TRIGGER trg_adm03_guard_chapters BEFORE UPDATE OR DELETE ON chapters
 FOR EACH ROW EXECUTE FUNCTION admin_editor_published_guard();
CREATE TRIGGER trg_adm03_guard_learning_programs BEFORE UPDATE OR DELETE ON learning_programs
 FOR EACH ROW EXECUTE FUNCTION admin_editor_published_guard();
CREATE TRIGGER trg_adm03_guard_traffic_signs BEFORE UPDATE OR DELETE ON traffic_signs
 FOR EACH ROW EXECUTE FUNCTION admin_editor_published_guard();
CREATE TRIGGER trg_adm03_guard_memory_tips BEFORE UPDATE OR DELETE ON memory_tips
 FOR EACH ROW EXECUTE FUNCTION admin_editor_published_guard();
-- Options and tree relationships must not mutate when attached to published content.
CREATE FUNCTION admin_editor_option_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE q UUID;
BEGIN
 IF TG_OP='DELETE' THEN q:=OLD.question_id; ELSE q:=NEW.question_id; END IF;
 IF EXISTS(SELECT 1 FROM questions WHERE id=q AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Options of published questions are immutable';
 END IF;
 IF TG_OP='UPDATE' AND OLD.question_id IS DISTINCT FROM NEW.question_id AND EXISTS(
     SELECT 1 FROM questions WHERE id=OLD.question_id AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Cannot reassign option from published question';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_adm03_guard_options BEFORE INSERT OR UPDATE OR DELETE ON question_options
 FOR EACH ROW EXECUTE FUNCTION admin_editor_option_guard();
-- Separate triggers prevent dereferencing NEW in DELETE.
CREATE FUNCTION admin_editor_qblock_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE cid UUID;
BEGIN
 IF TG_OP='DELETE' THEN cid:=OLD.chapter_id; ELSE cid:=NEW.chapter_id; END IF;
 IF EXISTS(SELECT 1 FROM chapters WHERE id=cid AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Published chapter structure is immutable';
 END IF;
 IF TG_OP='UPDATE' AND NEW.chapter_id IS DISTINCT FROM OLD.chapter_id AND EXISTS(
   SELECT 1 FROM chapters WHERE id=OLD.chapter_id AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Cannot reassign from published chapter';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_adm03_guard_qblocks BEFORE INSERT OR UPDATE OR DELETE ON question_blocks
 FOR EACH ROW EXECUTE FUNCTION admin_editor_qblock_guard();
CREATE FUNCTION admin_editor_cblock_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pid UUID;
BEGIN
 IF TG_OP='DELETE' THEN pid:=OLD.learning_program_id; ELSE pid:=NEW.learning_program_id; END IF;
 IF EXISTS(SELECT 1 FROM learning_programs WHERE id=pid AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Published learning program structure is immutable';
 END IF;
 IF TG_OP='UPDATE' AND NEW.learning_program_id IS DISTINCT FROM OLD.learning_program_id AND EXISTS(
   SELECT 1 FROM learning_programs WHERE id=OLD.learning_program_id AND status='PUBLISHED') THEN
   RAISE EXCEPTION 'Cannot reassign from published learning program';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_adm03_guard_cblocks BEFORE INSERT OR UPDATE OR DELETE ON chapter_blocks
 FOR EACH ROW EXECUTE FUNCTION admin_editor_cblock_guard();
