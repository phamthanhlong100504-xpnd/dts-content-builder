-- V21: Drop learning_programs and chapter_blocks tables
-- Triggers trg_adm03_guard_learning_programs, trg_learning_programs_updated_at,
-- trg_adm03_guard_cblocks, and trg_chapter_blocks_updated_at are dropped with the tables.
-- Note: Keep admin_editor_published_guard() intact because questions, chapters,
-- traffic_signs, and memory_tips still depend on it.

DROP TABLE IF EXISTS chapter_blocks CASCADE;
DROP TABLE IF EXISTS learning_programs CASCADE;

DROP FUNCTION IF EXISTS admin_editor_cblock_guard();
