-- A single editable draft and immutable publication snapshots. Only the active
-- publication is exposed by the anonymous display endpoints.
CREATE TABLE IF NOT EXISTS scene_composition_draft (
    id smallint PRIMARY KEY CHECK (id = 1),
    revision bigint NOT NULL DEFAULT 0,
    asset_id bigint REFERENCES scene_model_asset(id),
    bindings jsonb NOT NULL DEFAULT '[]'::jsonb,
    updated_by bigint REFERENCES app_user(id),
    updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO scene_composition_draft(id) VALUES (1) ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS scene_composition_publication (
    id bigserial PRIMARY KEY,
    asset_id bigint NOT NULL REFERENCES scene_model_asset(id),
    scene_type varchar(60) NOT NULL,
    bindings jsonb NOT NULL,
    active boolean NOT NULL DEFAULT false,
    published_by bigint NOT NULL REFERENCES app_user(id),
    published_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_scene_composition_active
    ON scene_composition_publication(active) WHERE active;
