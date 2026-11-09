-- Card06: simulation presets only. Existing theory, bank and guide tables are not altered.
CREATE TABLE simulation_preset_sets (
    preset_set_id UUID PRIMARY KEY,
    set_code VARCHAR(64) NOT NULL UNIQUE,
    source_set_id INTEGER NOT NULL UNIQUE CHECK (source_set_id BETWEEN 1 AND 15),
    CHECK (set_code = 'SIM-SET-' || lpad(source_set_id::text,2,'0'))
);
CREATE TABLE simulation_preset_versions (
    preset_version_id UUID PRIMARY KEY,
    preset_set_id UUID NOT NULL REFERENCES simulation_preset_sets(preset_set_id),
    bank_version VARCHAR(96) NOT NULL REFERENCES simulation_banks(bank_version),
    source_sha256 CHAR(64) NOT NULL CHECK (source_sha256 ~ '^[a-f0-9]{64}$'),
    manifest_sha256 CHAR(64) NOT NULL CHECK (manifest_sha256 ~ '^[a-f0-9]{64}$'),
    title VARCHAR(200) NOT NULL CHECK (length(btrim(title)) > 0),
    display_order INTEGER NOT NULL CHECK (display_order BETWEEN 1 AND 15),
    snapshot JSONB NOT NULL CHECK (jsonb_typeof(snapshot)='object'),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','PUBLISHED','ARCHIVED')),
    is_current BOOLEAN NOT NULL DEFAULT FALSE,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_by UUID,
    published_at TIMESTAMPTZ,
    archived_by UUID,
    archived_at TIMESTAMPTZ,
    UNIQUE (preset_set_id,manifest_sha256),
    UNIQUE (preset_version_id,bank_version),
    CHECK ((status='DRAFT' AND NOT is_current AND published_by IS NULL AND published_at IS NULL AND archived_by IS NULL AND archived_at IS NULL)
        OR (status='PUBLISHED' AND is_current AND published_by IS NOT NULL AND published_at IS NOT NULL AND archived_by IS NULL AND archived_at IS NULL)
        OR (status='ARCHIVED' AND NOT is_current AND published_by IS NOT NULL AND published_at IS NOT NULL AND archived_by IS NOT NULL AND archived_at IS NOT NULL))
);
CREATE UNIQUE INDEX uq_simulation_preset_current ON simulation_preset_versions(preset_set_id) WHERE is_current;
CREATE INDEX ix_simulation_preset_bank_current ON simulation_preset_versions(bank_version,display_order) WHERE is_current;
CREATE TABLE simulation_preset_items (
    preset_version_id UUID NOT NULL,
    bank_version VARCHAR(96) NOT NULL,
    position INTEGER NOT NULL CHECK (position BETWEEN 1 AND 10),
    scenario_id UUID NOT NULL,
    scenario_number INTEGER NOT NULL CHECK (scenario_number BETWEEN 1 AND 120),
    chapter_id INTEGER NOT NULL CHECK (chapter_id BETWEEN 1 AND 6),
    PRIMARY KEY (preset_version_id,position),
    UNIQUE (preset_version_id,scenario_id),
    UNIQUE (preset_version_id,scenario_number),
    FOREIGN KEY (preset_version_id,bank_version) REFERENCES simulation_preset_versions(preset_version_id,bank_version),
    FOREIGN KEY (bank_version,scenario_id) REFERENCES simulation_scenarios(bank_version,scenario_id)
);
CREATE FUNCTION guard_simulation_preset_set() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Simulation preset identity is immutable';
END $$;
CREATE TRIGGER simulation_preset_set_immutable BEFORE UPDATE OR DELETE ON simulation_preset_sets
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_preset_set();

CREATE FUNCTION guard_simulation_preset_item() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE v UUID; s VARCHAR(16);
BEGIN
    IF TG_OP='INSERT' THEN v:=NEW.preset_version_id; ELSE v:=OLD.preset_version_id; END IF;
    SELECT status INTO s FROM simulation_preset_versions WHERE preset_version_id=v FOR UPDATE;
    IF s IS DISTINCT FROM 'DRAFT' THEN RAISE EXCEPTION 'Published or archived preset items are immutable'; END IF;
    IF TG_OP='UPDATE' AND (NEW.preset_version_id<>OLD.preset_version_id OR NEW.bank_version<>OLD.bank_version) THEN
        RAISE EXCEPTION 'Preset item parent is immutable';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    IF NOT EXISTS (SELECT 1 FROM simulation_scenarios WHERE bank_version=NEW.bank_version AND scenario_id=NEW.scenario_id
        AND scenario_number=NEW.scenario_number AND chapter_id=NEW.chapter_id) THEN
        RAISE EXCEPTION 'Preset item differs from published bank';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER simulation_preset_item_immutable BEFORE INSERT OR UPDATE OR DELETE ON simulation_preset_items
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_preset_item();

CREATE FUNCTION guard_simulation_preset_version() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE b simulation_banks%ROWTYPE; set_identity simulation_preset_sets%ROWTYPE;
BEGIN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Preset versions cannot be deleted'; END IF;
    IF TG_OP='INSERT' THEN
        IF NEW.status<>'DRAFT' OR NEW.is_current OR NEW.published_at IS NOT NULL OR NEW.published_by IS NOT NULL
            OR NEW.archived_at IS NOT NULL OR NEW.archived_by IS NOT NULL THEN
            RAISE EXCEPTION 'Import an immutable draft before publication';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.preset_version_id,NEW.preset_set_id,NEW.bank_version,NEW.source_sha256,NEW.manifest_sha256,NEW.title,NEW.display_order,NEW.snapshot,NEW.created_by,NEW.created_at)
        IS DISTINCT FROM ROW(OLD.preset_version_id,OLD.preset_set_id,OLD.bank_version,OLD.source_sha256,OLD.manifest_sha256,OLD.title,OLD.display_order,OLD.snapshot,OLD.created_by,OLD.created_at) THEN
        RAISE EXCEPTION 'Preset version content and creation audit are immutable';
    END IF;
    IF OLD.status=NEW.status THEN
        IF ROW(NEW.is_current,NEW.published_by,NEW.published_at,NEW.archived_by,NEW.archived_at)
            IS DISTINCT FROM ROW(OLD.is_current,OLD.published_by,OLD.published_at,OLD.archived_by,OLD.archived_at) THEN
            RAISE EXCEPTION 'Preset lifecycle audit cannot be rewritten';
        END IF;
        RETURN NEW;
    END IF;
    IF OLD.status='PUBLISHED' AND NEW.status='ARCHIVED' THEN
        IF NEW.is_current OR NEW.published_by IS DISTINCT FROM OLD.published_by OR NEW.published_at IS DISTINCT FROM OLD.published_at
            OR NEW.archived_by IS NULL OR NEW.archived_at IS NULL THEN
            RAISE EXCEPTION 'Archive must preserve original publication audit';
        END IF;
        RETURN NEW;
    END IF;
    IF OLD.status<>'DRAFT' OR NEW.status<>'PUBLISHED' THEN RAISE EXCEPTION 'Archived preset versions cannot be reactivated'; END IF;
    SELECT * INTO b FROM simulation_banks WHERE bank_version=NEW.bank_version FOR SHARE;
    SELECT * INTO set_identity FROM simulation_preset_sets WHERE preset_set_id=NEW.preset_set_id;
    IF b.bank_version IS NULL OR b.status<>'PUBLISHED' OR NOT b.is_current THEN
        RAISE EXCEPTION 'Preset publication requires the current published bank';
    END IF;
    IF NOT NEW.is_current OR NEW.published_at IS NULL OR NEW.published_by IS NULL OR NEW.archived_at IS NOT NULL OR NEW.archived_by IS NOT NULL
        OR NEW.snapshot->>'bankVersion' IS DISTINCT FROM NEW.bank_version
        OR NEW.snapshot->>'bankManifestSha256' IS DISTINCT FROM b.manifest_sha256::text
        OR NEW.snapshot->>'scoringVersion' IS DISTINCT FROM b.snapshot->>'scoringVersion'
        OR NEW.snapshot->>'sourceSha256' IS DISTINCT FROM NEW.source_sha256::text
        OR NEW.snapshot->>'code' IS DISTINCT FROM set_identity.set_code
        OR NEW.snapshot->>'sourceSetId' IS DISTINCT FROM set_identity.source_set_id::text
        OR NEW.snapshot->>'title' IS DISTINCT FROM NEW.title
        OR NEW.snapshot->>'displayOrder' IS DISTINCT FROM NEW.display_order::text
        OR NEW.snapshot->>'totalScenarios' IS DISTINCT FROM '10'
        OR NEW.snapshot->>'maxTotalScore' IS DISTINCT FROM '50'
        OR NEW.snapshot->>'passingScore' IS DISTINCT FROM '35'
        OR jsonb_typeof(NEW.snapshot->'scenarios') IS DISTINCT FROM 'array'
        OR jsonb_array_length(NEW.snapshot->'scenarios')<>10 THEN
        RAISE EXCEPTION 'Preset snapshot metadata differs from its immutable parent';
    END IF;
    IF (SELECT count(*) FROM simulation_preset_items WHERE preset_version_id=NEW.preset_version_id)<>10 THEN
        RAISE EXCEPTION 'Preset publication requires ten unique positions';
    END IF;
    IF EXISTS (SELECT 1 FROM generate_series(1,6) AS chapters(chapter) WHERE
        (SELECT count(*) FROM simulation_preset_items WHERE preset_version_id=NEW.preset_version_id AND chapter_id=chapters.chapter)
            <> CASE WHEN chapters.chapter IN(2,4) THEN 1 ELSE 2 END) THEN
        RAISE EXCEPTION 'Preset chapter quota differs from V1';
    END IF;
    IF EXISTS (SELECT 1 FROM simulation_preset_items i WHERE i.preset_version_id=NEW.preset_version_id AND
        ((NEW.snapshot->'scenarios'->(i.position-1))->>'scenarioId' IS DISTINCT FROM i.scenario_id::text
         OR NOT EXISTS (SELECT 1 FROM jsonb_array_elements(b.snapshot->'scenarios') AS bank_items(scenario)
             WHERE bank_items.scenario->>'scenarioId'=i.scenario_id::text AND bank_items.scenario=(NEW.snapshot->'scenarios'->(i.position-1))))) THEN
        RAISE EXCEPTION 'Preset ordered snapshot differs from published scenarios';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER simulation_preset_version_immutable BEFORE INSERT OR UPDATE OR DELETE ON simulation_preset_versions
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_preset_version();
