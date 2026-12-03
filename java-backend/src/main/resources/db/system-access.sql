CREATE TABLE IF NOT EXISTS system_role (
    role_key varchar(60) PRIMARY KEY,
    name varchar(100) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    platform boolean NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS system_permission (
    permission_key varchar(100) PRIMARY KEY,
    label varchar(100) NOT NULL,
    platform boolean NOT NULL
);

CREATE TABLE IF NOT EXISTS system_role_permission (
    role_key varchar(60) NOT NULL REFERENCES system_role(role_key),
    permission_key varchar(100) NOT NULL REFERENCES system_permission(permission_key),
    PRIMARY KEY(role_key, permission_key)
);

CREATE TABLE IF NOT EXISTS system_department (
    id bigserial PRIMARY KEY,
    name varchar(100) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    all_buildings boolean NOT NULL DEFAULT false,
    legacy_user_id bigint UNIQUE REFERENCES app_user(id),
    UNIQUE(name)
);

CREATE TABLE IF NOT EXISTS system_department_building (
    department_id bigint NOT NULL REFERENCES system_department(id),
    building varchar(100) NOT NULL,
    PRIMARY KEY(department_id, building)
);

CREATE TABLE IF NOT EXISTS system_assignment (
    id bigserial PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES app_user(id),
    department_id bigint REFERENCES system_department(id),
    role_key varchar(60) NOT NULL REFERENCES system_role(role_key)
);

CREATE UNIQUE INDEX IF NOT EXISTS system_assignment_identity
    ON system_assignment(user_id, COALESCE(department_id, 0), role_key);

ALTER TABLE app_user ADD COLUMN IF NOT EXISTS system_access_migrated boolean NOT NULL DEFAULT false;
