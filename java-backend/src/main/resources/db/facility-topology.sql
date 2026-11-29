CREATE TABLE IF NOT EXISTS facility_system (
    id bigserial PRIMARY KEY,
    location_id bigint NOT NULL REFERENCES placement_location(id),
    code varchar(50) NOT NULL,
    name varchar(100) NOT NULL,
    UNIQUE (location_id, code)
);

CREATE TABLE IF NOT EXISTS facility_circuit (
    id bigserial PRIMARY KEY,
    system_id bigint NOT NULL REFERENCES facility_system(id),
    code varchar(50) NOT NULL,
    name varchar(100) NOT NULL,
    coverage_version bigint NOT NULL DEFAULT 0 CHECK (coverage_version >= 0),
    UNIQUE (system_id, code),
    UNIQUE (system_id, id)
);

CREATE TABLE IF NOT EXISTS facility_area (
    id bigserial PRIMARY KEY,
    system_id bigint NOT NULL REFERENCES facility_system(id),
    code varchar(50) NOT NULL,
    name varchar(100) NOT NULL,
    floor varchar(40),
    UNIQUE (system_id, code),
    UNIQUE (system_id, id)
);

CREATE TABLE IF NOT EXISTS facility_circuit_coverage (
    system_id bigint NOT NULL,
    circuit_id bigint NOT NULL,
    area_id bigint NOT NULL,
    PRIMARY KEY (circuit_id, area_id),
    FOREIGN KEY (system_id, circuit_id) REFERENCES facility_circuit(system_id, id),
    FOREIGN KEY (system_id, area_id) REFERENCES facility_area(system_id, id)
);

CREATE INDEX IF NOT EXISTS idx_facility_coverage_area ON facility_circuit_coverage (area_id);
