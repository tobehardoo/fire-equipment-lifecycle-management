ALTER TABLE equipment_item ADD COLUMN IF NOT EXISTS inspection_hold boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS inspection_remediation (
    id              bigserial PRIMARY KEY,
    item_id         bigint NOT NULL REFERENCES equipment_item(id),
    inspection_id   bigint NOT NULL UNIQUE REFERENCES inspection_record(id),
    location_id     bigint REFERENCES placement_location(id),
    status          varchar(20) NOT NULL CHECK (status IN ('REPORTED', 'ASSIGNED', 'REVIEW', 'RESOLVED', 'REFERRED_SCRAP')),
    disposition     varchar(20) CHECK (disposition IN ('ONSITE', 'MAINTENANCE', 'SCRAP')),
    assignee_id     bigint REFERENCES app_user(id),
    due_date        date NOT NULL,
    opened_at       timestamp NOT NULL,
    closed_at       timestamp,
    CHECK ((closed_at IS NULL) = (status IN ('REPORTED', 'ASSIGNED', 'REVIEW')))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_inspection_remediation_open_item
    ON inspection_remediation (item_id) WHERE closed_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_inspection_remediation_open_due
    ON inspection_remediation (location_id, due_date) WHERE closed_at IS NULL;

CREATE TABLE IF NOT EXISTS inspection_remediation_evidence (
    id              bigserial PRIMARY KEY,
    remediation_id  bigint NOT NULL REFERENCES inspection_remediation(id),
    event_id        bigint NOT NULL UNIQUE REFERENCES lifecycle_event(id),
    content_type    varchar(20) NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png')),
    content         bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 2097152)
);

CREATE INDEX IF NOT EXISTS idx_lifecycle_remediation
    ON lifecycle_event (related_id, id) WHERE related_type = 'INSPECTION_REMEDIATION';
