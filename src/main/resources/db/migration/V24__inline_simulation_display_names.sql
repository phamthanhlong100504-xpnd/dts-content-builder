-- Consolidate simulation display names onto existing simulation_chapters & simulation_scenarios tables
-- and remove the 2 separate display_names override tables.

ALTER TABLE simulation_scenarios
    ADD COLUMN IF NOT EXISTS title VARCHAR(200);

CREATE OR REPLACE FUNCTION guard_simulation_published_child() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE v VARCHAR(96);
BEGIN
    IF TG_OP = 'INSERT' THEN v := NEW.bank_version; ELSE v := OLD.bank_version; END IF;
    -- Serialize child changes with concurrent publication of the same bank.
    PERFORM 1 FROM simulation_banks WHERE bank_version = v FOR UPDATE;
    IF EXISTS (SELECT 1 FROM simulation_banks WHERE bank_version = v AND status = 'PUBLISHED') THEN
        IF TG_OP = 'UPDATE' THEN
            IF TG_TABLE_NAME = 'simulation_chapters' THEN
                IF NEW.bank_version = OLD.bank_version
                   AND NEW.chapter_id = OLD.chapter_id
                   AND NEW.total_scenarios = OLD.total_scenarios
                   AND btrim(NEW.name) <> '' THEN
                    RETURN NEW;
                END IF;
            ELSIF TG_TABLE_NAME = 'simulation_scenarios' THEN
                IF NEW.bank_version = OLD.bank_version
                   AND NEW.scenario_id = OLD.scenario_id
                   AND NEW.scenario_number = OLD.scenario_number
                   AND NEW.chapter_id = OLD.chapter_id
                   AND NEW.video_media_id = OLD.video_media_id
                   AND NEW.thumbnail_media_id = OLD.thumbnail_media_id
                   AND NEW.duration_ms = OLD.duration_ms THEN
                    RETURN NEW;
                END IF;
            END IF;
        END IF;
        RAISE EXCEPTION 'Published simulation content is immutable';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.bank_version <> OLD.bank_version THEN
        RAISE EXCEPTION 'Simulation bank reference is immutable';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;

DO $$
BEGIN
    IF to_regclass('public.simulation_chapter_display_names') IS NOT NULL THEN
        UPDATE simulation_chapters c
        SET name = btrim(d.display_name)
        FROM simulation_chapter_display_names d
        WHERE c.bank_version = d.bank_version
          AND c.chapter_id = d.chapter_id
          AND btrim(d.display_name) <> '';
    END IF;

    UPDATE simulation_scenarios s
    SET title = LEFT(btrim(elem->>'title'), 200)
    FROM simulation_banks b,
         LATERAL jsonb_array_elements(b.snapshot->'scenarios') AS elem
    WHERE b.bank_version = s.bank_version
      AND elem->>'scenarioId' = s.scenario_id::text
      AND (s.title IS NULL OR btrim(s.title) = '')
      AND COALESCE(btrim(elem->>'title'), '') <> '';

    IF to_regclass('public.simulation_scenario_display_names') IS NOT NULL THEN
        UPDATE simulation_scenarios s
        SET title = LEFT(btrim(d.display_name), 200)
        FROM simulation_scenario_display_names d
        WHERE s.bank_version = d.bank_version
          AND s.scenario_id = d.scenario_id
          AND btrim(d.display_name) <> '';
    END IF;
END $$;

DROP TABLE IF EXISTS simulation_chapter_display_names CASCADE;
DROP TABLE IF EXISTS simulation_scenario_display_names CASCADE;
