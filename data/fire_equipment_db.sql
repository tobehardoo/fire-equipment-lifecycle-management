-- ============================================================
-- 消防器材全生命周期管理 数据库初始化
-- ============================================================
-- 领域语言见根目录 CONTEXT.md；关键取舍见 docs/adr/0001~0005。
--
-- 表清单（13 主表 + 1 待办表）：
--   型号与器材   equipment_model / equipment_item
--   空间        placement_location
--   采购        purchase_request / purchase_order / order_detail / supplier
--   履约        logistics
--   生命周期    inspection_record / maintenance_record / lifecycle_event
--   系统        user / audit_log / todo
--
-- 注意：不存在 inventory 数量表。可用台数按 model + status 聚合，
-- 原因见 docs/adr/0003-equipment-item-replaces-quantity-inventory.md。
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ------------------------------------------------------------
-- 型号：检验与使用年限的规则载体
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `equipment_model`;
CREATE TABLE `equipment_model` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '型号ID',
  `model_code` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '型号编码',
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '型号名称，如 手提式干粉灭火器 MFZ/ABC4',
  `category` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '器材类别(灭火器/消火栓/火灾探测/应急照明/防火门/防烟面罩)',
  `specification` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '规格参数',
  `unit` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT '台' COMMENT '计量单位',
  `purchase_price` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '参考采购单价',
  `supplier_id` bigint DEFAULT NULL COMMENT '常用供应商ID',
  `inspection_cycle_days` int NOT NULL DEFAULT '365' COMMENT '检验周期(天)，0 表示免检',
  `maintenance_cycle_days` int DEFAULT NULL COMMENT '维保周期(天)，NULL 表示无需定期维保',
  `service_life_years` int NOT NULL DEFAULT '10' COMMENT '使用年限，超龄须报废',
  `requires_pressure_test` tinyint NOT NULL DEFAULT '0' COMMENT '是否需试压(0-否, 1-是)',
  `description` text COLLATE utf8mb4_unicode_ci COMMENT '说明与适用标准',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_model_code` (`model_code`),
  KEY `idx_category` (`category`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='器材型号';

-- ------------------------------------------------------------
-- 器材个体：系统的一等公民，一台一行
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `equipment_item`;
CREATE TABLE `equipment_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '器材ID',
  `equipment_no` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '器材编号，唯一且终身不变',
  `model_id` bigint NOT NULL COMMENT '型号ID',
  `serial_no` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '出厂序列号',
  `status` tinyint NOT NULL DEFAULT '10' COMMENT '阶段(10-待入库, 20-在库, 30-在用, 40-维保中, 50-待报废, 60-已报废)',
  `location_id` bigint DEFAULT NULL COMMENT '当前点位ID，仅在用/待报废时非空',
  `supplier_id` bigint DEFAULT NULL COMMENT '来源供应商ID',
  `purchase_order_id` bigint DEFAULT NULL COMMENT '来源采购单ID',
  `produced_at` date DEFAULT NULL COMMENT '出厂日期',
  `enabled_at` datetime DEFAULT NULL COMMENT '启用时间，履历起点',
  `expire_at` date NOT NULL COMMENT '报废期限(按型号使用年限推算)',
  `next_inspection_at` date DEFAULT NULL COMMENT '下次检验日期',
  `next_maintenance_at` date DEFAULT NULL COMMENT '下次维保日期',
  `last_inspection_at` datetime DEFAULT NULL COMMENT '最近检验时间',
  `last_maintenance_at` datetime DEFAULT NULL COMMENT '最近维保时间',
  `version` int NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_equipment_no` (`equipment_no`),
  KEY `idx_model_status` (`model_id`, `status`),
  KEY `idx_location` (`location_id`),
  KEY `idx_next_inspection` (`next_inspection_at`),
  KEY `idx_next_maintenance` (`next_maintenance_at`),
  KEY `idx_expire` (`expire_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='器材个体';

-- ------------------------------------------------------------
-- 点位：器材部署的物理位置
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `placement_location`;
CREATE TABLE `placement_location` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '点位ID',
  `location_code` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '点位编码，如 A-3F-东',
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '点位名称',
  `building` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '楼栋',
  `floor` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '楼层',
  `area` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '区域',
  `category_required` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '该点位应配器材类别，逗号分隔',
  `responsible_user_id` bigint DEFAULT NULL COMMENT '点位责任人ID',
  `description` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '说明',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_location_code` (`location_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='点位';

-- ------------------------------------------------------------
-- 供应商
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `supplier`;
CREATE TABLE `supplier` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '供应商ID',
  `supplier_code` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '供应商编码',
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '供应商名称',
  `contact_person` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系人',
  `phone` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '联系电话',
  `email` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '邮箱',
  `address` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '地址',
  `credit_rating` char(1) COLLATE utf8mb4_unicode_ci DEFAULT 'B' COMMENT '信用评级(A-优秀, B-良好, C-一般, D-较差)',
  `status` tinyint DEFAULT '1' COMMENT '合作状态(1-合作中, 2-已终止, 3-审核中)',
  `delivery_on_time_rate` decimal(5,2) DEFAULT NULL COMMENT '交付准时率(%)，由历史采购单推算',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_code` (`supplier_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='供应商';

-- ------------------------------------------------------------
-- 采购申请：意图表达，尚未承诺金额
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `purchase_request`;
CREATE TABLE `purchase_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '申请ID',
  `request_no` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '申请单号',
  `model_id` bigint NOT NULL COMMENT '型号ID',
  `quantity` int NOT NULL DEFAULT '1' COMMENT '申请数量',
  `reason` tinyint NOT NULL DEFAULT '1' COMMENT '事由(1-补库, 2-新增点位, 3-报废替换)',
  `target_location_id` bigint DEFAULT NULL COMMENT '目标点位ID',
  `status` tinyint NOT NULL DEFAULT '10' COMMENT '状态(10-待审批, 20-已批准, 30-已驳回, 40-已转采购单)',
  `applicant_id` bigint DEFAULT NULL COMMENT '申请人ID',
  `approver_id` bigint DEFAULT NULL COMMENT '审批人ID',
  `approved_at` datetime DEFAULT NULL COMMENT '审批时间',
  `reject_reason` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '驳回原因',
  `source` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT 'MANUAL' COMMENT '来源(MANUAL-人工, AGENT-Agent提议, SCHEDULED-巡检生成)',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_request_no` (`request_no`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='采购申请';

-- ------------------------------------------------------------
-- 采购单
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `purchase_order`;
CREATE TABLE `purchase_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '采购单ID',
  `order_number` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '采购单号',
  `request_id` bigint DEFAULT NULL COMMENT '来源申请ID',
  `supplier_id` bigint DEFAULT NULL COMMENT '供应商ID',
  `total_amount` decimal(12,2) DEFAULT '0.00' COMMENT '订单总金额',
  `status` tinyint DEFAULT '10' COMMENT '状态(10-待审核, 20-已审核, 30-采购中, 40-已入库, 50-已取消)',
  `order_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `expected_delivery_date` date DEFAULT NULL COMMENT '预计交货日期',
  `actual_delivery_date` date DEFAULT NULL COMMENT '实际交货日期',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `idempotency_key` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '幂等键，Agent 重试防重复下单',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_number` (`order_number`),
  UNIQUE KEY `uk_idempotency_key` (`idempotency_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='采购单';

DROP TABLE IF EXISTS `order_detail`;
CREATE TABLE `order_detail` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '明细ID',
  `order_id` bigint NOT NULL COMMENT '采购单ID',
  `model_id` bigint NOT NULL COMMENT '型号ID',
  `quantity` int NOT NULL DEFAULT '1' COMMENT '采购数量',
  `unit_price` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '采购单价',
  `subtotal` decimal(12,2) NOT NULL DEFAULT '0.00' COMMENT '小计金额',
  `inbound_quantity` int NOT NULL DEFAULT '0' COMMENT '已实体化入库数量',
  `remark` varchar(200) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_order` (`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='采购单明细';

-- ------------------------------------------------------------
-- 物流
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `logistics`;
CREATE TABLE `logistics` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物流ID',
  `order_id` bigint NOT NULL COMMENT '采购单ID',
  `logistics_company` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '物流公司',
  `tracking_number` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '运单号',
  `ship_time` datetime DEFAULT NULL COMMENT '发货时间',
  `estimated_arrival_time` datetime DEFAULT NULL COMMENT '预计到达时间',
  `actual_arrival_time` datetime DEFAULT NULL COMMENT '实际到达时间',
  `status` tinyint DEFAULT '1' COMMENT '状态(1-待发货, 2-运输中, 3-已签收, 4-异常)',
  `receiver` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '收货人',
  `remark` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '备注',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_order` (`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='物流';

-- ------------------------------------------------------------
-- 巡检记录：不改变状态，只留痕
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `inspection_record`;
CREATE TABLE `inspection_record` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '巡检记录ID',
  `item_id` bigint NOT NULL COMMENT '器材ID',
  `inspector_id` bigint DEFAULT NULL COMMENT '巡检人ID',
  `inspected_at` datetime NOT NULL COMMENT '巡检时间',
  `result` tinyint NOT NULL DEFAULT '1' COMMENT '结果(1-正常, 2-异常)',
  `anomaly_desc` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '异常描述',
  `photo_path` varchar(300) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '现场照片路径',
  `source` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT 'MANUAL' COMMENT '来源(MANUAL-人工录入, AGENT_DRAFT-Agent预填待确认)',
  `todo_id` bigint DEFAULT NULL COMMENT '关联待办ID',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_item_time` (`item_id`, `inspected_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='巡检记录';

-- ------------------------------------------------------------
-- 维保记录
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `maintenance_record`;
CREATE TABLE `maintenance_record` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '维保记录ID',
  `item_id` bigint NOT NULL COMMENT '器材ID',
  `maintenance_type` tinyint NOT NULL DEFAULT '1' COMMENT '类型(1-充装, 2-换件, 3-试压, 4-其他)',
  `performed_at` datetime NOT NULL COMMENT '维保时间',
  `vendor` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行方',
  `cost` decimal(10,2) DEFAULT NULL COMMENT '费用',
  `next_due_at` date DEFAULT NULL COMMENT '本次维保推导的下次到期日',
  `report_path` varchar(300) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '报告文件路径',
  `operator_id` bigint DEFAULT NULL COMMENT '录入人ID',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_item_time` (`item_id`, `performed_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='维保记录';

-- ------------------------------------------------------------
-- 履历事件：一台器材的全部历史
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `lifecycle_event`;
CREATE TABLE `lifecycle_event` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '事件ID',
  `item_id` bigint NOT NULL COMMENT '器材ID',
  `event_type` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '事件(CREATED/INBOUND/ENABLED/TRANSFERRED/INSPECTED/MAINTAINED/SCRAPPED)',
  `from_status` tinyint DEFAULT NULL COMMENT '变更前阶段',
  `to_status` tinyint DEFAULT NULL COMMENT '变更后阶段',
  `occurred_at` datetime NOT NULL COMMENT '发生时间',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `related_id` bigint DEFAULT NULL COMMENT '关联记录ID(巡检/维保/采购单等)',
  `related_type` varchar(30) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '关联记录类型',
  `detail` json DEFAULT NULL COMMENT '事件详情快照',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_item_time` (`item_id`, `occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='器材履历事件';

-- ------------------------------------------------------------
-- 用户
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `user`;
CREATE TABLE `user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `username` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '用户名',
  `password` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '密码(加密)',
  `real_name` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '真实姓名',
  `role` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT 'inspector' COMMENT '角色(admin-管理员, safety_officer-安全员, inspector-巡检员, purchaser-采购员)',
  `department` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT '安全部' COMMENT '部门',
  `phone` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '电话',
  `email` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '邮箱',
  `status` tinyint DEFAULT '1' COMMENT '状态(1-正常, 2-禁用)',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户';

-- ------------------------------------------------------------
-- Agent 写操作审计：AI 写入必须可追责
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `audit_log`;
CREATE TABLE `audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '审计ID',
  `user_id` bigint DEFAULT NULL COMMENT '发起用户ID',
  `thread_id` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '会话线程ID',
  `agent_name` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行的 Agent 名称',
  `tool_name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '工具名',
  `args_json` json DEFAULT NULL COMMENT '工具参数快照',
  `result_summary` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '结果摘要',
  `approval_required` tinyint DEFAULT '0' COMMENT '是否需审批(0-否, 1-是)',
  `approved_by` bigint DEFAULT NULL COMMENT '审批人ID',
  `approved_at` datetime DEFAULT NULL COMMENT '审批时间',
  `idempotency_key` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '本次写操作幂等键',
  `created_at` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
  PRIMARY KEY (`id`),
  KEY `idx_user_time` (`user_id`, `created_at`),
  KEY `idx_tool` (`tool_name`),
  KEY `idx_thread` (`thread_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent写操作审计';

-- ------------------------------------------------------------
-- 待办（P2 引入）：主动巡检的落点，不做消息推送
-- ------------------------------------------------------------
DROP TABLE IF EXISTS `todo`;
CREATE TABLE `todo` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '待办ID',
  `item_id` bigint NOT NULL COMMENT '器材ID',
  `todo_type` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型(INSPECTION-检验, MAINTENANCE-维保, SCRAP-报废)',
  `due_date` date NOT NULL COMMENT '应完成日期',
  `alert_window` tinyint DEFAULT NULL COMMENT '预警档位(30/15/7)，超期后为 NULL',
  `priority` tinyint NOT NULL DEFAULT '3' COMMENT '优先级(1-最高, 5-最低)',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态(0-待处理, 1-已处理)',
  `source` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT 'SCHEDULED' COMMENT '来源(SCHEDULED-定时巡检, AGENT-Agent生成, MANUAL-人工)',
  `handled_at` datetime DEFAULT NULL COMMENT '处理时间',
  `handled_by` bigint DEFAULT NULL COMMENT '处理人ID',
  `deleted` tinyint DEFAULT '0' COMMENT '删除标志(0-未删除, 1-已删除)',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_item_type_due` (`item_id`, `todo_type`, `due_date`),
  KEY `idx_status_due` (`status`, `due_date`),
  KEY `idx_priority` (`priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='器材待办';

SET FOREIGN_KEY_CHECKS = 1;
