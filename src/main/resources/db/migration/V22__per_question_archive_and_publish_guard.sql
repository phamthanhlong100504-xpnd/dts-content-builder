-- ============================================================================
-- V22: Support per-question versioning (PUBLISHED -> ARCHIVED + controlled
--      editorial publish via session setting dts.allow_editorial_publish)
-- ============================================================================

CREATE OR REPLACE FUNCTION admin_theory_protect_published_question()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    allow_publish BOOLEAN := COALESCE(current_setting('dts.allow_editorial_publish', true), 'false') = 'true';
BEGIN
    IF TG_OP = 'INSERT' AND NEW.status = 'PUBLISHED'
       AND COALESCE(NEW.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
       AND NOT allow_publish THEN
        RAISE EXCEPTION 'published official questions can only be created by the reviewed release workflow';
    END IF;

    IF TG_OP = 'DELETE' AND OLD.status = 'PUBLISHED'
       AND COALESCE(OLD.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
       AND NOT allow_publish THEN
        RAISE EXCEPTION 'published official bank question is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.status = 'PUBLISHED'
       AND COALESCE(OLD.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
       AND NOT allow_publish THEN
        IF NEW.status IN ('ARCHIVED', 'HIDDEN')
           AND NEW.type = OLD.type
           AND NEW.content = OLD.content
           AND NEW.deleted_at IS NULL THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'published official bank question is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND NEW.status = 'PUBLISHED'
       AND COALESCE(NEW.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
       AND NOT allow_publish THEN
        RAISE EXCEPTION 'cannot promote official bank records outside the reviewed release workflow';
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION admin_editor_published_guard()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    allow_publish BOOLEAN := COALESCE(current_setting('dts.allow_editorial_publish', true), 'false') = 'true';
BEGIN
    IF TG_OP = 'DELETE' AND OLD.status = 'PUBLISHED' AND NOT allow_publish THEN
        RAISE EXCEPTION 'Published learner content is immutable; use reviewed versioned release';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.status = 'PUBLISHED' AND NOT allow_publish THEN
        IF NEW.status IN ('ARCHIVED', 'HIDDEN') AND NEW.deleted_at IS NULL THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'Published learner content is immutable; use reviewed versioned release';
    END IF;

    IF TG_OP = 'UPDATE' AND NEW.status = 'PUBLISHED' AND NOT allow_publish THEN
        RAISE EXCEPTION 'Direct promotion to published content is forbidden';
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION admin_theory_protect_published_option()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    target_question UUID;
    allow_publish BOOLEAN := COALESCE(current_setting('dts.allow_editorial_publish', true), 'false') = 'true';
BEGIN
    IF allow_publish THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN
        target_question := OLD.question_id;
    ELSE
        target_question := NEW.question_id;
    END IF;

    IF EXISTS (
        SELECT 1 FROM questions q
        WHERE q.id = target_question
          AND q.status = 'PUBLISHED'
          AND COALESCE(q.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
    ) THEN
        RAISE EXCEPTION 'published official bank option is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.question_id IS DISTINCT FROM NEW.question_id AND EXISTS (
        SELECT 1 FROM questions q
        WHERE q.id = OLD.question_id
          AND q.status = 'PUBLISHED'
          AND COALESCE(q.metadata->>'bankVersion', '') LIKE 'dts-2026-600-%'
    ) THEN
        RAISE EXCEPTION 'cannot reassign an official bank option';
    END IF;

    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION admin_editor_option_guard()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    q UUID;
    allow_publish BOOLEAN := COALESCE(current_setting('dts.allow_editorial_publish', true), 'false') = 'true';
BEGIN
    IF allow_publish THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN q := OLD.question_id; ELSE q := NEW.question_id; END IF;
    IF EXISTS (SELECT 1 FROM questions WHERE id = q AND status = 'PUBLISHED') THEN
        RAISE EXCEPTION 'Options of published questions are immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND OLD.question_id IS DISTINCT FROM NEW.question_id
       AND EXISTS (SELECT 1 FROM questions WHERE id = OLD.question_id AND status = 'PUBLISHED') THEN
        RAISE EXCEPTION 'Cannot reassign option from published question';
    END IF;

    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION admin_editor_qblock_guard()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    cid UUID;
    allow_publish BOOLEAN := COALESCE(current_setting('dts.allow_editorial_publish', true), 'false') = 'true';
BEGIN
    IF allow_publish THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN cid := OLD.chapter_id; ELSE cid := NEW.chapter_id; END IF;
    IF EXISTS (SELECT 1 FROM chapters WHERE id = cid AND status = 'PUBLISHED') THEN
        RAISE EXCEPTION 'Published chapter structure is immutable';
    END IF;

    IF TG_OP = 'UPDATE' AND NEW.chapter_id IS DISTINCT FROM OLD.chapter_id
       AND EXISTS (SELECT 1 FROM chapters WHERE id = OLD.chapter_id AND status = 'PUBLISHED') THEN
        RAISE EXCEPTION 'Cannot reassign from published chapter';
    END IF;

    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END
$$;
