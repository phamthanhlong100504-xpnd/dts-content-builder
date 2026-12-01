-- =========================================================================
-- V20: Remove unused admin draft/revision/release/audit workflow tables
-- Drops the 5 admin governance tables (and 16 V19 admin views/triggers),
-- retaining only the 13 core theory, reference, and simulation content tables.
-- =========================================================================

-- 1. Drop V19 compatibility views for admin drafts, releases, revisions, and audit logs
DROP VIEW IF EXISTS
    admin03_review_bindings,
    admin03_workflow_audit,
    admin_active_content_releases,
    admin_editor_audit,
    admin_editor_drafts,
    admin_release_audit,
    admin_release_content_reviews,
    admin_release_media_object_proofs,
    admin_release_snapshot_evidence,
    admin_revision_audit,
    admin_simulation_bank_drafts,
    admin_simulation_draft_audit,
    admin_simulation_preset_drafts,
    admin_simulation_preset_reviews,
    admin_theory_bank_draft_audit,
    admin_theory_bank_drafts
CASCADE;

-- 2. Drop the 5 admin governance tables
DROP TABLE IF EXISTS
    admin_release_consumers,
    admin_content_releases,
    admin_content_drafts,
    admin_content_revisions,
    admin_audit_logs
CASCADE;

-- 3. Drop orphaned trigger functions associated exclusively with removed admin workflow tables/views
DROP FUNCTION IF EXISTS
    trg_audit_insert(),
    admin03_release_guard(),
    admin03_immutable_binding(),
    admin03_theory_header_freeze_guard(),
    admin03_theory_insert_guard(),
    protect_admin_revision_audit(),
    protect_admin_release_audit(),
    protect_admin_release_snapshot_evidence(),
    guard_admin_release_content_review_insert(),
    protect_admin_release_content_review(),
    admin_theory_audit_append_only(),
    admin_theory_question_guard(),
    admin_editor_audit_immutable(),
    admin_editor_draft_guard(),
    guard_admin_simulation_draft(),
    protect_admin_simulation_preset_review()
CASCADE;
