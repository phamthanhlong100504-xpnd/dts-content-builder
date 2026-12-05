#!/usr/bin/env bash
set -euo pipefail

migration=${1:?Pass the path to V23__simulation_display_names.sql}
test -s "$migration"
postgres_container=${CONTENT_BUILDER_POSTGRES_CONTAINER:-dts-postgres}

{
  cat <<'SQL'
SET LOCAL lock_timeout = '10s';
SET LOCAL statement_timeout = '30s';
SET LOCAL search_path TO public, pg_catalog;
SELECT pg_advisory_xact_lock(462433, 23);

DO $$
BEGIN
    IF current_database() <> 'content-builder' THEN
        RAISE EXCEPTION 'V23 requires the content-builder database';
    END IF;

    IF to_regclass('public.simulation_chapters') IS NULL
        OR to_regclass('public.simulation_scenarios') IS NULL THEN
        RAISE EXCEPTION 'V23 requires the existing simulation chapters and scenarios tables';
    END IF;

    IF (to_regclass('public.simulation_chapter_display_names') IS NULL)
        <> (to_regclass('public.simulation_scenario_display_names') IS NULL) THEN
        RAISE EXCEPTION 'V23 schema is incomplete; check both display-name tables before deployment';
    END IF;
END
$$;

SELECT to_regclass('public.simulation_chapter_display_names') IS NULL AS apply_v23 \gset
\if :apply_v23
\echo Applying Content Builder V23 simulation display-name migration
SQL
  cat "$migration"
  printf '\n'
  cat <<'SQL'
\else
\echo Content Builder V23 display-name tables already exist
\endif

SELECT bank_version, chapter_id, display_name FROM public.simulation_chapter_display_names LIMIT 0;
SELECT bank_version, scenario_id, display_name FROM public.simulation_scenario_display_names LIMIT 0;
SQL
} | PGPASSWORD="${CI_DB_PASSWORD:-}" docker exec --user postgres -e PGPASSWORD -i "$postgres_container" \
    psql -X -w --username=postgres --dbname=content-builder --set=ON_ERROR_STOP=1 --single-transaction --file=-
