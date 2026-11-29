CREATE TABLE IF NOT EXISTS facility_case (
    id BIGSERIAL PRIMARY KEY,
    facility_id BIGINT NOT NULL REFERENCES facility_system(id),
    scope_location_id BIGINT NOT NULL REFERENCES placement_location(id),
    facility_code VARCHAR(60) NOT NULL,
    facility_name VARCHAR(160) NOT NULL,
    building VARCHAR(100) NOT NULL,
    kind VARCHAR(12) NOT NULL CHECK (kind IN ('FAULT','PLANNED')),
    source VARCHAR(12) NOT NULL CHECK (source IN ('MANUAL','SIMULATION','SCHEDULED')),
    status VARCHAR(15) NOT NULL CHECK (status IN ('REPORTED','OPEN','ACTIVE','CLOSED','CANCELLED')),
    summary VARCHAR(500) NOT NULL,
    occurred_at TIMESTAMP,
    reported_at TIMESTAMP NOT NULL,
    reported_by BIGINT NOT NULL REFERENCES app_user(id),
    reporter_name VARCHAR(100) NOT NULL,
    verified_at TIMESTAMP,
    actual_started_at TIMESTAMP,
    closed_at TIMESTAMP,
    closed_by BIGINT REFERENCES app_user(id),
    closed_by_name VARCHAR(100),
    latest_version INTEGER NOT NULL DEFAULT 0 CHECK (latest_version >= 0),
    circuit_ids JSONB NOT NULL,
    candidates JSONB NOT NULL,
    replay_key VARCHAR(128),
    replay_digest VARCHAR(64),
    archive JSONB,
    UNIQUE (facility_id, replay_key)
);

CREATE INDEX IF NOT EXISTS idx_facility_case_scope ON facility_case(scope_location_id, reported_at DESC, id DESC);

CREATE TABLE IF NOT EXISTS facility_case_plan (
    case_id BIGINT NOT NULL REFERENCES facility_case(id),
    version INTEGER NOT NULL CHECK (version > 0),
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
    impacts JSONB NOT NULL,
    window_start TIMESTAMP,
    window_end TIMESTAMP,
    assignee_id BIGINT NOT NULL REFERENCES app_user(id),
    assignee_name VARCHAR(100) NOT NULL,
    measures VARCHAR(2000) NOT NULL,
    due_at TIMESTAMP NOT NULL,
    submitted_at TIMESTAMP NOT NULL,
    submitted_by BIGINT NOT NULL REFERENCES app_user(id),
    approved_at TIMESTAMP,
    approved_by BIGINT REFERENCES app_user(id),
    decision_note VARCHAR(1000),
    executed_at TIMESTAMP,
    PRIMARY KEY (case_id, version)
);

CREATE TABLE IF NOT EXISTS facility_case_impact (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL REFERENCES facility_case(id),
    circuit_id BIGINT NOT NULL REFERENCES facility_circuit(id),
    area_id BIGINT NOT NULL REFERENCES facility_area(id),
    circuit_code VARCHAR(60) NOT NULL,
    circuit_name VARCHAR(160) NOT NULL,
    area_code VARCHAR(60) NOT NULL,
    area_name VARCHAR(160) NOT NULL,
    floor VARCHAR(100),
    coverage_version BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL CHECK (status IN ('ACTIVE','REINSPECTION_PASSED','REINSPECTION_FAILED','RESTORED')),
    activated_at TIMESTAMP NOT NULL,
    tested_by BIGINT REFERENCES app_user(id),
    tested_at TIMESTAMP,
    restored_by BIGINT REFERENCES app_user(id),
    restored_at TIMESTAMP,
    UNIQUE (case_id, circuit_id, area_id)
);

CREATE INDEX IF NOT EXISTS idx_facility_impact_area ON facility_case_impact(area_id, case_id);

CREATE TABLE IF NOT EXISTS facility_case_event (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL REFERENCES facility_case(id),
    event_type VARCHAR(32) NOT NULL,
    actor_id BIGINT NOT NULL REFERENCES app_user(id),
    actor_name VARCHAR(100) NOT NULL,
    occurred_at TIMESTAMP NOT NULL,
    note VARCHAR(1000),
    detail JSONB NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_facility_event_case ON facility_case_event(case_id, id);

CREATE TABLE IF NOT EXISTS facility_case_attachment (
    id BIGSERIAL PRIMARY KEY,
    event_id BIGINT UNIQUE NOT NULL REFERENCES facility_case_event(id),
    file_name VARCHAR(160) NOT NULL,
    media_type VARCHAR(60) NOT NULL,
    digest VARCHAR(64) NOT NULL,
    content BYTEA NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 2097152)
);
