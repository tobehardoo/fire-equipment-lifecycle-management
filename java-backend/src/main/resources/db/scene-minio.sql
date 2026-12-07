-- Track external MinIO object key when GLB assets are stored in object storage.
ALTER TABLE scene_model_asset
    ADD COLUMN IF NOT EXISTS storage_object_key varchar(255);
