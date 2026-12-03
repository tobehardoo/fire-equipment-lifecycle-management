WITH systems AS (
    INSERT INTO facility_system (location_id, code, name, category)
    SELECT l.id, seed.code, seed.name, 'fire_alarm'
    FROM (VALUES ('A-1F-东', 'FAC-ALARM-A', '1号楼火灾自动报警系统'),
                 ('B-1F-配电室', 'FAC-ALARM-B', '2号楼火灾自动报警系统')) seed(location_code, code, name)
    JOIN placement_location l ON l.location_code = seed.location_code AND l.deleted = 0
    WHERE l.description = '演示点位' AND NOT EXISTS (SELECT 1 FROM facility_system)
    ON CONFLICT (location_id, code) DO NOTHING
    RETURNING id, code
), circuits AS (
    INSERT INTO facility_circuit (system_id, code, name, coverage_version)
    SELECT s.id, seed.code, seed.name, 1
    FROM (VALUES ('FAC-ALARM-A', 'R1', '二层报警回路一'),
                 ('FAC-ALARM-A', 'R2', '二层报警回路二'),
                 ('FAC-ALARM-B', 'R3', '一层报警回路')) seed(system_code, code, name)
    JOIN systems s ON s.code = seed.system_code
    RETURNING id, system_id, code
), areas AS (
    INSERT INTO facility_area (system_id, code, name, floor)
    SELECT s.id, seed.code, seed.name, seed.floor
    FROM (VALUES ('FAC-ALARM-A', 'EAST', '二层东区', '2F'),
                 ('FAC-ALARM-A', 'WEST', '二层西区', '2F'),
                 ('FAC-ALARM-B', 'LOBBY', '一层大厅', '1F')) seed(system_code, code, name, floor)
    JOIN systems s ON s.code = seed.system_code
    RETURNING id, system_id, code
)
INSERT INTO facility_circuit_coverage (system_id, circuit_id, area_id)
SELECT s.id, c.id, a.id
FROM (VALUES ('FAC-ALARM-A', 'R1', 'EAST'),
             ('FAC-ALARM-A', 'R1', 'WEST'),
             ('FAC-ALARM-A', 'R2', 'EAST'),
             ('FAC-ALARM-B', 'R3', 'LOBBY')) seed(system_code, circuit_code, area_code)
JOIN systems s ON s.code = seed.system_code
JOIN circuits c ON c.system_id = s.id AND c.code = seed.circuit_code
JOIN areas a ON a.system_id = s.id AND a.code = seed.area_code;
