CREATE TABLE IF NOT EXISTS scene_model_asset (
    id bigserial PRIMARY KEY,
    name varchar(120) NOT NULL,
    scene_type varchar(60) NOT NULL,
    original_filename varchar(200) NOT NULL,
    byte_length integer NOT NULL CHECK (byte_length > 0),
    sha256 char(64) NOT NULL,
    nodes jsonb NOT NULL,
    mesh_count integer NOT NULL CHECK (mesh_count > 0),
    enabled boolean NOT NULL DEFAULT true,
    uploaded_by bigint REFERENCES app_user(id),
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE scene_model_asset ADD COLUMN IF NOT EXISTS archived_at timestamp;
ALTER TABLE scene_model_asset ADD COLUMN IF NOT EXISTS archived_by bigint REFERENCES app_user(id);
CREATE INDEX IF NOT EXISTS idx_scene_model_asset_created ON scene_model_asset(created_at DESC, id DESC);

-- Keep binary content out of the metadata query used by the management list.
CREATE TABLE IF NOT EXISTS scene_model_blob (
    asset_id bigint PRIMARY KEY REFERENCES scene_model_asset(id) ON DELETE CASCADE,
    content bytea NOT NULL
);
