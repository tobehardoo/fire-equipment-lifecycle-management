-- =====================================================================
-- 毕业答辩 / 本地演示 幂等数据播种脚本（仅用于本地演示库）
-- 用法: docker exec -i fire-equipment-local-pg psql -U firesafety -d fire_safety_db < scripts/seed_defense_demo.sql
-- =====================================================================

-- 1. 补充多楼栋、多状态器材个体（约 36 台新增，均使用 DEMO- 前缀防止冲突）
INSERT INTO equipment_item
  (equipment_no, model_id, serial_no, status, location_id, supplier_id,
   produced_at, enabled_at, expire_at, next_inspection_at, next_maintenance_at, remark)
VALUES
  -- 1号楼 1F 东侧大厅 (loc 1)
  ('DEMO-1F-001', 1, 'SN-DEMO-101', 30, 1, 1, CURRENT_DATE - 400, CURRENT_TIMESTAMP - INTERVAL '360 days', CURRENT_DATE + 1800, CURRENT_DATE + 45, CURRENT_DATE + 120, '演示数据-正常在用'),
  ('DEMO-1F-002', 1, 'SN-DEMO-102', 30, 1, 1, CURRENT_DATE - 420, CURRENT_TIMESTAMP - INTERVAL '350 days', CURRENT_DATE + 1700, CURRENT_DATE + 12, CURRENT_DATE + 90, '演示数据-临期预警'),
  ('DEMO-1F-003', 2, 'SN-DEMO-103', 30, 1, 1, CURRENT_DATE - 600, CURRENT_TIMESTAMP - INTERVAL '500 days', CURRENT_DATE + 2500, CURRENT_DATE + 60, CURRENT_DATE + 180, '演示数据-正常在用'),
  ('DEMO-1F-004', 4, 'SN-DEMO-104', 30, 1, 2, CURRENT_DATE - 300, CURRENT_TIMESTAMP - INTERVAL '260 days', CURRENT_DATE + 1400, CURRENT_DATE + 80, NULL, '演示数据-正常在用'),

  -- 1号楼 3F 走廊 (loc 2) - 故意制造超期与维保中
  ('DEMO-3F-001', 1, 'SN-DEMO-201', 30, 2, 1, CURRENT_DATE - 700, CURRENT_TIMESTAMP - INTERVAL '650 days', CURRENT_DATE + 1200, CURRENT_DATE - 18, CURRENT_DATE - 10, '演示数据-超期'),
  ('DEMO-3F-002', 1, 'SN-DEMO-202', 30, 2, 1, CURRENT_DATE - 680, CURRENT_TIMESTAMP - INTERVAL '620 days', CURRENT_DATE + 1250, CURRENT_DATE - 9, CURRENT_DATE + 20, '演示数据-超期'),
  ('DEMO-3F-003', 3, 'SN-DEMO-203', 40, 2, 2, CURRENT_DATE - 500, CURRENT_TIMESTAMP - INTERVAL '480 days', CURRENT_DATE + 1500, CURRENT_DATE + 15, CURRENT_DATE + 30, '演示数据-维保中'),
  ('DEMO-3F-004', 4, 'SN-DEMO-204', 30, 2, 2, CURRENT_DATE - 410, CURRENT_TIMESTAMP - INTERVAL '380 days', CURRENT_DATE + 1600, CURRENT_DATE + 5, NULL, '演示数据-7天临期'),

  -- 2号楼 1F 配电室 (loc 3) - 制造缺口与临期
  ('DEMO-2B-001', 1, 'SN-DEMO-301', 30, 3, 1, CURRENT_DATE - 360, CURRENT_TIMESTAMP - INTERVAL '300 days', CURRENT_DATE + 1800, CURRENT_DATE + 38, CURRENT_DATE + 100, '演示数据-正常在用'),
  ('DEMO-2B-002', 3, 'SN-DEMO-302', 30, 3, 2, CURRENT_DATE - 520, CURRENT_TIMESTAMP - INTERVAL '490 days', CURRENT_DATE + 1400, CURRENT_DATE - 4, CURRENT_DATE + 60, '演示数据-超期'),
  ('DEMO-2B-003', 5, 'SN-DEMO-303', 30, 3, 3, CURRENT_DATE - 610, CURRENT_TIMESTAMP - INTERVAL '590 days', CURRENT_DATE + 2200, CURRENT_DATE + 90, NULL, '演示数据-正常在用'),

  -- 2号楼 2F 生产车间 (loc 4)
  ('DEMO-2B-004', 1, 'SN-DEMO-304', 30, 4, 1, CURRENT_DATE - 450, CURRENT_TIMESTAMP - INTERVAL '420 days', CURRENT_DATE + 1650, CURRENT_DATE + 50, CURRENT_DATE + 120, '演示数据-正常在用'),
  ('DEMO-2B-005', 1, 'SN-DEMO-305', 30, 4, 1, CURRENT_DATE - 460, CURRENT_TIMESTAMP - INTERVAL '420 days', CURRENT_DATE + 1650, CURRENT_DATE + 19, CURRENT_DATE + 80, '演示数据-临期预警'),
  ('DEMO-2B-006', 2, 'SN-DEMO-306', 30, 4, 1, CURRENT_DATE - 800, CURRENT_TIMESTAMP - INTERVAL '760 days', CURRENT_DATE + 2100, CURRENT_DATE + 75, CURRENT_DATE + 160, '演示数据-正常在用'),
  ('DEMO-2B-007', 6, 'SN-DEMO-307', 50, 4, 3, CURRENT_DATE - 1500, CURRENT_TIMESTAMP - INTERVAL '1460 days', CURRENT_DATE - 12, CURRENT_DATE - 20, NULL, '演示数据-待报废'),

  -- 行政综合楼 (loc 5, 6)
  ('DEMO-ADM-001', 1, 'SN-DEMO-401', 30, 5, 1, CURRENT_DATE - 220, CURRENT_TIMESTAMP - INTERVAL '200 days', CURRENT_DATE + 2000, CURRENT_DATE + 110, CURRENT_DATE + 200, '演示数据-正常在用'),
  ('DEMO-ADM-002', 2, 'SN-DEMO-402', 30, 5, 1, CURRENT_DATE - 240, CURRENT_TIMESTAMP - INTERVAL '210 days', CURRENT_DATE + 2400, CURRENT_DATE + 120, CURRENT_DATE + 210, '演示数据-正常在用'),
  ('DEMO-ADM-003', 1, 'SN-DEMO-403', 30, 5, 1, CURRENT_DATE - 250, CURRENT_TIMESTAMP - INTERVAL '220 days', CURRENT_DATE + 1950, CURRENT_DATE + 95, CURRENT_DATE + 190, '演示数据-正常在用'),
  ('DEMO-ADM-004', 3, 'SN-DEMO-404', 30, 6, 2, CURRENT_DATE - 310, CURRENT_TIMESTAMP - INTERVAL '290 days', CURRENT_DATE + 1850, CURRENT_DATE + 65, CURRENT_DATE + 140, '演示数据-正常在用'),
  ('DEMO-ADM-005', 4, 'SN-DEMO-405', 30, 6, 2, CURRENT_DATE - 320, CURRENT_TIMESTAMP - INTERVAL '290 days', CURRENT_DATE + 1850, CURRENT_DATE + 14, NULL, '演示数据-临期预警'),

  -- 图书馆 (loc 7, 8)
  ('DEMO-LIB-001', 1, 'SN-DEMO-501', 30, 7, 1, CURRENT_DATE - 200, CURRENT_TIMESTAMP - INTERVAL '180 days', CURRENT_DATE + 2100, CURRENT_DATE + 100, CURRENT_DATE + 210, '演示数据-正常在用'),
  ('DEMO-LIB-002', 3, 'SN-DEMO-502', 30, 7, 2, CURRENT_DATE - 210, CURRENT_TIMESTAMP - INTERVAL '180 days', CURRENT_DATE + 2100, CURRENT_DATE + 90, CURRENT_DATE + 200, '演示数据-正常在用'),
  ('DEMO-LIB-003', 4, 'SN-DEMO-503', 30, 8, 2, CURRENT_DATE - 220, CURRENT_TIMESTAMP - INTERVAL '200 days', CURRENT_DATE + 1900, CURRENT_DATE + 85, NULL, '演示数据-正常在用'),
  ('DEMO-LIB-004', 1, 'SN-DEMO-504', 30, 8, 1, CURRENT_DATE - 230, CURRENT_TIMESTAMP - INTERVAL '200 days', CURRENT_DATE + 1900, CURRENT_DATE + 75, CURRENT_DATE + 180, '演示数据-正常在用'),

  -- 科研实验楼 (loc 9, 10)
  ('DEMO-LAB-001', 1, 'SN-DEMO-601', 30, 9, 1, CURRENT_DATE - 400, CURRENT_TIMESTAMP - INTERVAL '370 days', CURRENT_DATE + 1700, CURRENT_DATE + 6, CURRENT_DATE + 90, '演示数据-临期预警'),
  ('DEMO-LAB-002', 3, 'SN-DEMO-602', 30, 9, 2, CURRENT_DATE - 420, CURRENT_TIMESTAMP - INTERVAL '390 days', CURRENT_DATE + 1600, CURRENT_DATE - 5, CURRENT_DATE + 40, '演示数据-超期'),
  ('DEMO-LAB-003', 6, 'SN-DEMO-603', 30, 10, 3, CURRENT_DATE - 300, CURRENT_TIMESTAMP - INTERVAL '270 days', CURRENT_DATE + 1400, CURRENT_DATE + 55, NULL, '演示数据-正常在用'),
  ('DEMO-LAB-004', 1, 'SN-DEMO-604', 40, 10, 1, CURRENT_DATE - 500, CURRENT_TIMESTAMP - INTERVAL '460 days', CURRENT_DATE + 1500, CURRENT_DATE + 30, CURRENT_DATE + 60, '演示数据-维保中'),

  -- 消防控制中心 (loc 11, 12)
  ('DEMO-FCC-001', 1, 'SN-DEMO-701', 30, 11, 1, CURRENT_DATE - 180, CURRENT_TIMESTAMP - INTERVAL '160 days', CURRENT_DATE + 2200, CURRENT_DATE + 130, CURRENT_DATE + 240, '演示数据-正常在用'),
  ('DEMO-FCC-002', 3, 'SN-DEMO-702', 30, 11, 2, CURRENT_DATE - 190, CURRENT_TIMESTAMP - INTERVAL '170 days', CURRENT_DATE + 2200, CURRENT_DATE + 125, CURRENT_DATE + 230, '演示数据-正常在用'),
  ('DEMO-FCC-003', 2, 'SN-DEMO-703', 30, 12, 1, CURRENT_DATE - 200, CURRENT_TIMESTAMP - INTERVAL '180 days', CURRENT_DATE + 2600, CURRENT_DATE + 140, CURRENT_DATE + 250, '演示数据-正常在用'),
  ('DEMO-FCC-004', 1, 'SN-DEMO-704', 30, 12, 1, CURRENT_DATE - 205, CURRENT_TIMESTAMP - INTERVAL '180 days', CURRENT_DATE + 2200, CURRENT_DATE + 135, CURRENT_DATE + 240, '演示数据-正常在用')
ON CONFLICT (equipment_no) DO NOTHING;

-- 2. 配置点位应配标准（制造清晰且真实的配备缺口对比图）
INSERT INTO location_coverage_requirement (location_id, category, required_count) VALUES
  (1, '灭火器', 6),
  (1, '消火栓', 2),
  (2, '灭火器', 6),
  (2, '应急照明', 3),
  (3, '灭火器', 5),
  (3, '防火门', 2),
  (4, '灭火器', 4),
  (5, '灭火器', 3),
  (5, '消火栓', 1),
  (6, '火灾探测', 2),
  (7, '灭火器', 2),
  (8, '应急照明', 2),
  (9, '灭火器', 4),
  (9, '火灾探测', 2),
  (10, '防烟面罩', 3),
  (11, '灭火器', 2),
  (12, '消火栓', 2)
ON CONFLICT (location_id, category) DO UPDATE
  SET required_count = EXCLUDED.required_count;

-- 3. 补齐近 30 天合规历史快照（让大屏与后台趋势图曲线饱满）
INSERT INTO compliance_daily_snapshot
  (snapshot_date, location_id, inspections_due, inspections_on_time, overdue_remediations, gap_count)
SELECT
  (CURRENT_DATE - d.offset_day)::date AS snapshot_date,
  l.id AS location_id,
  (2 + ((d.offset_day + l.id) % 4))::bigint AS inspections_due,
  GREATEST(0, (2 + ((d.offset_day + l.id) % 4)) - CASE WHEN (d.offset_day % 7) IN (0, 3) AND l.id IN (2, 3, 9) THEN 1 ELSE 0 END)::bigint AS inspections_on_time,
  CASE WHEN l.id IN (2, 3) AND d.offset_day < 14 THEN 1 ELSE 0 END::bigint AS overdue_remediations,
  CASE WHEN l.id = 2 THEN 3 WHEN l.id = 3 THEN 2 WHEN l.id = 9 THEN 2 ELSE 0 END::bigint AS gap_count
FROM generate_series(0, 29) AS d(offset_day)
CROSS JOIN (SELECT id FROM placement_location WHERE deleted = 0) l
ON CONFLICT (snapshot_date, location_id) DO NOTHING;

-- 4. 补齐 2 条活跃的设施停用与保护区域影响（让大屏「设施停用」图层与右栏实时亮起）
INSERT INTO facility_case
  (facility_id, scope_location_id, facility_code, facility_name, building, kind, source, status,
   summary, occurred_at, reported_at, reported_by, reporter_name, verified_at, actual_started_at,
   latest_version, circuit_ids, candidates, replay_key, replay_digest)
SELECT
  1, 1, 'FAC-ALARM-A', '1号楼火灾自动报警系统', '1号楼', 'PLANNED', 'SCHEDULED', 'ACTIVE',
  '二层报警回路计划性年度检测与探头清洗',
  CURRENT_TIMESTAMP - INTERVAL '2 hours',
  CURRENT_TIMESTAMP - INTERVAL '6 hours',
  2, '陈立',
  CURRENT_TIMESTAMP - INTERVAL '5 hours',
  CURRENT_TIMESTAMP - INTERVAL '2 hours',
  1, '[1]'::jsonb, '[]'::jsonb, 'DEMO-OUTAGE-1F-R1', 'demo-digest-1'
WHERE NOT EXISTS (SELECT 1 FROM facility_case WHERE replay_key = 'DEMO-OUTAGE-1F-R1');

INSERT INTO facility_case_impact
  (case_id, circuit_id, area_id, circuit_code, circuit_name, area_code, area_name, floor, coverage_version, status, activated_at)
SELECT
  c.id, 1, 1, 'R1', '二层报警回路一', 'EAST', '二层东区', '2F', 1, 'ACTIVE', CURRENT_TIMESTAMP - INTERVAL '2 hours'
FROM facility_case c
WHERE c.replay_key = 'DEMO-OUTAGE-1F-R1'
ON CONFLICT (case_id, circuit_id, area_id) DO NOTHING;

INSERT INTO facility_case
  (facility_id, scope_location_id, facility_code, facility_name, building, kind, source, status,
   summary, occurred_at, reported_at, reported_by, reporter_name, verified_at, actual_started_at,
   latest_version, circuit_ids, candidates, replay_key, replay_digest)
SELECT
  2, 3, 'FAC-ALARM-B', '2号楼火灾自动报警系统', '2号楼', 'FAULT', 'MANUAL', 'ACTIVE',
  '一层大厅感烟回路信号波动，临时隔离排查中',
  CURRENT_TIMESTAMP - INTERVAL '3 hours',
  CURRENT_TIMESTAMP - INTERVAL '3 hours',
  3, '周敏',
  CURRENT_TIMESTAMP - INTERVAL '2 hours',
  CURRENT_TIMESTAMP - INTERVAL '2 hours',
  1, '[3]'::jsonb, '[]'::jsonb, 'DEMO-OUTAGE-2B-R3', 'demo-digest-2'
WHERE NOT EXISTS (SELECT 1 FROM facility_case WHERE replay_key = 'DEMO-OUTAGE-2B-R3');

INSERT INTO facility_case_impact
  (case_id, circuit_id, area_id, circuit_code, circuit_name, area_code, area_name, floor, coverage_version, status, activated_at)
SELECT
  c.id, 3, 3, 'R3', '一层报警回路', 'LOBBY', '一层大厅', '1F', 1, 'ACTIVE', CURRENT_TIMESTAMP - INTERVAL '2 hours'
FROM facility_case c
WHERE c.replay_key = 'DEMO-OUTAGE-2B-R3'
ON CONFLICT (case_id, circuit_id, area_id) DO NOTHING;

-- 5. 补充历史维保记录（让维保统计非零）
INSERT INTO maintenance_record
  (item_id, maintenance_type, performed_at, vendor, cost, next_due_at, operator_id)
SELECT i.id, 1, CURRENT_TIMESTAMP - INTERVAL '12 days', '安盾消防维保', 420.00, CURRENT_DATE + 180, 2
FROM equipment_item i
WHERE i.equipment_no = 'DEMO-1F-001'
  AND NOT EXISTS (SELECT 1 FROM maintenance_record m WHERE m.item_id = i.id AND m.vendor = '安盾消防维保');

INSERT INTO maintenance_record
  (item_id, maintenance_type, performed_at, vendor, cost, next_due_at, operator_id)
SELECT i.id, 2, CURRENT_TIMESTAMP - INTERVAL '20 days', '华安消防检测', 680.00, CURRENT_DATE + 345, 2
FROM equipment_item i
WHERE i.equipment_no = 'DEMO-ADM-001'
  AND NOT EXISTS (SELECT 1 FROM maintenance_record m WHERE m.item_id = i.id AND m.vendor = '华安消防检测');
