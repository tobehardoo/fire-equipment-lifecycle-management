ALTER TABLE todo ADD COLUMN IF NOT EXISTS location_at_creation bigint REFERENCES placement_location(id);

CREATE TABLE IF NOT EXISTS location_coverage_requirement (
    location_id bigint NOT NULL REFERENCES placement_location (id),
    category varchar(50) NOT NULL,
    required_count integer NOT NULL CHECK (required_count BETWEEN 1 AND 9999),
    PRIMARY KEY (location_id, category)
);

CREATE TABLE IF NOT EXISTS compliance_daily_snapshot (
    snapshot_date date NOT NULL,
    location_id bigint NOT NULL REFERENCES placement_location (id),
    inspections_due bigint NOT NULL,
    inspections_on_time bigint NOT NULL,
    overdue_remediations bigint NOT NULL,
    gap_count bigint NOT NULL,
    PRIMARY KEY (snapshot_date, location_id)
);

CREATE INDEX IF NOT EXISTS idx_compliance_snapshot_location_date
    ON compliance_daily_snapshot (location_id, snapshot_date DESC);
