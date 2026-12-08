CREATE TABLE IF NOT EXISTS site_region (
    id bigserial PRIMARY KEY,
    code varchar(40) NOT NULL UNIQUE,
    name varchar(80) NOT NULL,
    sort_order integer NOT NULL DEFAULT 10,
    enabled boolean NOT NULL DEFAULT true,
    create_time timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS site_building (
    id bigserial PRIMARY KEY,
    region_id bigint NOT NULL REFERENCES site_region(id),
    code varchar(40) NOT NULL UNIQUE,
    name varchar(80) NOT NULL UNIQUE,
    sort_order integer NOT NULL DEFAULT 10,
    enabled boolean NOT NULL DEFAULT true,
    create_time timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE placement_location ADD COLUMN IF NOT EXISTS region_id bigint REFERENCES site_region(id);
ALTER TABLE placement_location ADD COLUMN IF NOT EXISTS building_id bigint REFERENCES site_building(id);

CREATE INDEX IF NOT EXISTS idx_site_building_region ON site_building (region_id);
CREATE INDEX IF NOT EXISTS idx_placement_location_region ON placement_location (region_id);
CREATE INDEX IF NOT EXISTS idx_placement_location_building_id ON placement_location (building_id);

-- 幂等播种默认区域，并将存量点位按楼栋平滑归属到对应区域与楼栋
INSERT INTO site_region (code, name, sort_order, enabled) VALUES
    ('east', '东区', 10, true),
    ('west', '西区', 20, true)
ON CONFLICT (code) DO NOTHING;

INSERT INTO site_building (region_id, code, name, sort_order, enabled)
SELECT
    CASE WHEN b.building LIKE '1%' OR b.building LIKE 'A%' THEN (SELECT id FROM site_region WHERE code = 'east' LIMIT 1)
         ELSE (SELECT id FROM site_region WHERE code = 'west' LIMIT 1) END,
    'BLD-' || dense_rank() OVER (ORDER BY b.building),
    b.building,
    dense_rank() OVER (ORDER BY b.building) * 10,
    true
FROM (
    SELECT DISTINCT building FROM placement_location WHERE deleted = 0 AND building IS NOT NULL AND trim(building) <> ''
) b
ON CONFLICT (name) DO NOTHING;

UPDATE placement_location l
SET building_id = sb.id,
    region_id = sb.region_id
FROM site_building sb
WHERE l.building = sb.name
  AND (l.building_id IS NULL OR l.region_id IS NULL);
