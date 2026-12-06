#!/usr/bin/env bash
set -euo pipefail

migration=${1:?Pass the path to V24__inline_simulation_display_names.sql}
test -s "$migration"

{
  cat <<'SQL'
SET LOCAL lock_timeout = '10s';
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path TO public, pg_catalog;
SELECT pg_advisory_xact_lock(462433, 24);

DO $$
BEGIN
    IF current_database() <> 'content-builder' THEN
        RAISE EXCEPTION 'V24 requires the content-builder database';
    END IF;

    IF to_regclass('public.simulation_chapters') IS NULL
        OR to_regclass('public.simulation_scenarios') IS NULL THEN
        RAISE EXCEPTION 'V24 requires the existing simulation chapters and scenarios tables';
    END IF;
END
$$;

SELECT (
    NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'simulation_scenarios'
          AND column_name = 'title'
    )
    OR to_regclass('public.simulation_chapter_display_names') IS NOT NULL
    OR to_regclass('public.simulation_scenario_display_names') IS NOT NULL
) AS apply_v24 \gset
\if :apply_v24
\echo Applying Content Builder V24 inline simulation display-name migration
SQL
  cat "$migration"
  printf '\n'
  cat <<'SQL'
\else
\echo Content Builder V24 simulation display-name schema already applied
\endif

SELECT bank_version, chapter_id, name FROM public.simulation_chapters LIMIT 0;
SELECT bank_version, scenario_id, title FROM public.simulation_scenarios LIMIT 0;
DO $$
BEGIN
    IF to_regclass('public.simulation_chapter_display_names') IS NOT NULL
        OR to_regclass('public.simulation_scenario_display_names') IS NOT NULL THEN
        RAISE EXCEPTION 'V24 verification failed: display_names tables still exist';
    END IF;
END
$$;
SQL
} | docker compose run --rm --no-deps -T content-builder-schema \
    psql -X -w --set=ON_ERROR_STOP=1 --single-transaction --file=-
