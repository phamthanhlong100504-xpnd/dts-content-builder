-- Card 01: versioned simulation content. Existing theory schema/data stay unchanged.
CREATE TABLE simulation_banks (
    bank_version VARCHAR(96) PRIMARY KEY,
    manifest_sha256 CHAR(64) NOT NULL,
    snapshot JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','PUBLISHED')),
    is_current BOOLEAN NOT NULL DEFAULT FALSE,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_by UUID,
    published_at TIMESTAMPTZ,
    CHECK (NOT is_current OR status = 'PUBLISHED'),
    CHECK ((status = 'DRAFT' AND published_at IS NULL AND published_by IS NULL)
        OR (status = 'PUBLISHED' AND published_at IS NOT NULL AND published_by IS NOT NULL))
);
CREATE UNIQUE INDEX uq_simulation_current_bank ON simulation_banks(is_current) WHERE is_current;
CREATE TABLE simulation_chapters (
    bank_version VARCHAR(96) NOT NULL REFERENCES simulation_banks(bank_version),
    chapter_id INTEGER NOT NULL CHECK (chapter_id BETWEEN 1 AND 6),
    name TEXT NOT NULL,
    total_scenarios INTEGER NOT NULL CHECK (total_scenarios > 0),
    PRIMARY KEY (bank_version, chapter_id)
);
CREATE TABLE simulation_scenarios (
    bank_version VARCHAR(96) NOT NULL,
    scenario_id UUID NOT NULL,
    scenario_number INTEGER NOT NULL CHECK (scenario_number BETWEEN 1 AND 120),
    chapter_id INTEGER NOT NULL,
    video_media_id UUID NOT NULL,
    thumbnail_media_id UUID NOT NULL,
    duration_ms INTEGER NOT NULL CHECK (duration_ms > 0),
    PRIMARY KEY (bank_version, scenario_id),
    UNIQUE (bank_version, scenario_number),
    UNIQUE (bank_version, video_media_id),
    UNIQUE (bank_version, thumbnail_media_id),
    FOREIGN KEY (bank_version, chapter_id) REFERENCES simulation_chapters(bank_version, chapter_id),
    CHECK (video_media_id <> thumbnail_media_id)
);
CREATE FUNCTION guard_simulation_published_child() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE v VARCHAR(96);
BEGIN
    IF TG_OP = 'INSERT' THEN v := NEW.bank_version; ELSE v := OLD.bank_version; END IF;
    -- Serialize child changes with concurrent publication of the same bank.
    PERFORM 1 FROM simulation_banks WHERE bank_version = v FOR UPDATE;
    IF EXISTS (SELECT 1 FROM simulation_banks WHERE bank_version = v AND status = 'PUBLISHED') THEN
        RAISE EXCEPTION 'Published simulation content is immutable';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.bank_version <> OLD.bank_version THEN
        RAISE EXCEPTION 'Simulation bank reference is immutable';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER simulation_chapter_immutable BEFORE INSERT OR UPDATE OR DELETE ON simulation_chapters
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_published_child();
CREATE TRIGGER simulation_scenario_immutable BEFORE INSERT OR UPDATE OR DELETE ON simulation_scenarios
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_published_child();
CREATE FUNCTION guard_simulation_bank() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND OLD.status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published simulation bank cannot be deleted';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    IF NEW.bank_version <> OLD.bank_version OR NEW.manifest_sha256 <> OLD.manifest_sha256
        OR NEW.snapshot <> OLD.snapshot OR NEW.created_by <> OLD.created_by OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Simulation snapshot is immutable';
    END IF;
    IF OLD.status = 'PUBLISHED' AND (NEW.status <> OLD.status
        OR NEW.published_at IS DISTINCT FROM OLD.published_at OR NEW.published_by IS DISTINCT FROM OLD.published_by) THEN
        RAISE EXCEPTION 'Published simulation bank is immutable';
    END IF;
    IF NEW.status = 'PUBLISHED' AND OLD.status = 'DRAFT' THEN
        IF (SELECT count(*) FROM simulation_chapters WHERE bank_version = NEW.bank_version) <> 6
            OR (SELECT count(*) FROM simulation_scenarios WHERE bank_version = NEW.bank_version) <> 120
            OR EXISTS (SELECT 1 FROM simulation_chapters c WHERE c.bank_version = NEW.bank_version
                AND c.total_scenarios <> (SELECT count(*) FROM simulation_scenarios s
                    WHERE s.bank_version = c.bank_version AND s.chapter_id = c.chapter_id)) THEN
            RAISE EXCEPTION 'Simulation publication requires 6 complete chapters and 120 scenarios';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER simulation_bank_immutable BEFORE UPDATE OR DELETE ON simulation_banks
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_bank();
