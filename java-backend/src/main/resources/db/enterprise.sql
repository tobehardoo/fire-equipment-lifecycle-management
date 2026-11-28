ALTER TABLE app_user ADD COLUMN IF NOT EXISTS limit_to_buildings boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS business_user_building_scope (
    user_id bigint NOT NULL REFERENCES app_user(id),
    building varchar(60) NOT NULL,
    PRIMARY KEY (user_id, building)
);

ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS item_id bigint;
CREATE INDEX IF NOT EXISTS idx_audit_log_item_time ON audit_log (item_id, created_at DESC);

CREATE TABLE IF NOT EXISTS equipment_model_inspection_checklist (
    model_id bigint PRIMARY KEY REFERENCES equipment_model(id),
    labels text[] NOT NULL
);

CREATE TABLE IF NOT EXISTS inspection_checklist_submission (
    inspection_id bigint PRIMARY KEY REFERENCES inspection_record(id),
    answers jsonb NOT NULL,
    photo_content_type varchar(20),
    photo bytea
);
ALTER TABLE inspection_checklist_submission ADD COLUMN IF NOT EXISTS item_id bigint REFERENCES equipment_item(id);
ALTER TABLE inspection_checklist_submission ADD COLUMN IF NOT EXISTS inspector_id bigint REFERENCES app_user(id);
ALTER TABLE inspection_checklist_submission ADD COLUMN IF NOT EXISTS submission_key varchar(64);
ALTER TABLE inspection_checklist_submission ADD COLUMN IF NOT EXISTS request_digest varchar(64);
CREATE UNIQUE INDEX IF NOT EXISTS uk_inspection_checklist_submission_key
    ON inspection_checklist_submission(item_id, inspector_id, submission_key);
