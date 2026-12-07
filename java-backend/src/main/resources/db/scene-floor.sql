-- Extend scene composition draft and publication snapshots with floor-level
-- models and placement_location marker coordinates.
ALTER TABLE scene_composition_draft
    ADD COLUMN IF NOT EXISTS floor_bindings jsonb NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE scene_composition_publication
    ADD COLUMN IF NOT EXISTS floor_bindings jsonb NOT NULL DEFAULT '[]'::jsonb;
