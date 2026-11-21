-- ============================================================
-- 消防器材全生命周期管理 表结构（PostgreSQL 16）
-- ============================================================
-- 由 DatabaseInitializer 在应用启动时执行，因此必须保持幂等：只建不删。
-- 需要重置演示数据时，先 DROP DATABASE fire_safety_db，再重建空库并重启应用。
--
-- 领域语言见根目录 CONTEXT.md；关键取舍见 docs/adr/0001~0005。
--
-- 与 MySQL 版的差异：
--   1. 自增主键用 bigserial；tinyint 用 smallint；datetime 用 timestamp。
--   2. 不使用 ON UPDATE CURRENT_TIMESTAMP，update_time 由 MyBatis-Plus 填充。
--   3. user 是 PostgreSQL 保留字，表名改为 app_user。
--   4. 无数量库存表：可用台数按 model + status 聚合（ADR 0003）。
--   5. JSON 载荷暂用 text 存储，避免 jsonb 与 MyBatis 的类型映射开销。
-- ============================================================

-- ------------------------------------------------------------
-- 型号：检验与使用年限的规则载体
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS equipment_model (
    id                      bigserial PRIMARY KEY,
    model_code              varchar(50)  NOT NULL UNIQUE,          -- 型号编码
    name                    varchar(100) NOT NULL,                 -- 型号名称
    category                varchar(50),                           -- 灭火器/消火栓/火灾探测/应急照明/防火门/防烟面罩
    specification           varchar(200),                          -- 规格参数
    unit                    varchar(20)  DEFAULT '台',              -- 计量单位
    purchase_price          numeric(10, 2) NOT NULL DEFAULT 0.00,  -- 参考采购单价
    supplier_id             bigint,                                -- 常用供应商
    inspection_cycle_days   integer      NOT NULL DEFAULT 365,     -- 检验周期(天)，0 表示免检
    maintenance_cycle_days  integer,                               -- 维保周期(天)，NULL 表示无需定期维保
    service_life_years      integer      NOT NULL DEFAULT 10,      -- 使用年限，超龄须报废
    requires_pressure_test  smallint     NOT NULL DEFAULT 0,       -- 是否需试压(0-否,1-是)
    description             text,                                  -- 说明与适用标准
    deleted                 smallint     DEFAULT 0,                -- 逻辑删除(0-未删,1-已删)
    create_time             timestamp    DEFAULT CURRENT_TIMESTAMP,
    update_time             timestamp    DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_equipment_model_category ON equipment_model (category);
COMMENT ON TABLE equipment_model IS '器材型号：检验周期与使用年限的配置载体';

-- ------------------------------------------------------------
-- 器材个体：系统的一等公民，一台一行
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS equipment_item (
    id                   bigserial PRIMARY KEY,
    equipment_no         varchar(50) NOT NULL UNIQUE,     -- 器材编号，终身不变
    model_id             bigint      NOT NULL,
    serial_no            varchar(100),                    -- 出厂序列号
    status               smallint    NOT NULL DEFAULT 10, -- 10待入库 20在库 30在用 40维保中 50待报废 60已报废
    location_id          bigint,                          -- 当前点位，仅在用/待报废时非空
    supplier_id          bigint,
    purchase_order_id    bigint,
    produced_at          date,
    enabled_at           timestamp,                       -- 启用时间，履历起点
    expire_at            date        NOT NULL,            -- 报废期限，按型号使用年限推算
    next_inspection_at   date,
    next_maintenance_at  date,
    last_inspection_at   timestamp,
    last_maintenance_at  timestamp,
    version              integer     NOT NULL DEFAULT 0,  -- 乐观锁版本号
    remark               varchar(500),
    deleted              smallint    DEFAULT 0,
    create_time          timestamp   DEFAULT CURRENT_TIMESTAMP,
    update_time          timestamp   DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_equipment_item_model_status ON equipment_item (model_id, status);
CREATE INDEX IF NOT EXISTS idx_equipment_item_location ON equipment_item (location_id);
CREATE INDEX IF NOT EXISTS idx_equipment_item_next_inspection ON equipment_item (next_inspection_at);
CREATE INDEX IF NOT EXISTS idx_equipment_item_next_maintenance ON equipment_item (next_maintenance_at);
CREATE INDEX IF NOT EXISTS idx_equipment_item_expire ON equipment_item (expire_at);
COMMENT ON TABLE equipment_item IS '器材个体：可用台数由本表按型号与阶段聚合，不落数量字段';

-- ------------------------------------------------------------
-- 点位：器材部署的物理位置
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS placement_location (
    id                  bigserial PRIMARY KEY,
    location_code       varchar(50)  NOT NULL UNIQUE,  -- 点位编码，如 A-3F-东
    name                varchar(100) NOT NULL,
    building            varchar(50),
    floor               varchar(20),
    area                varchar(50),
    category_required   varchar(200),                  -- 应配器材类别，逗号分隔
    responsible_user_id bigint,
    description         varchar(500),
    deleted             smallint     DEFAULT 0,
    create_time         timestamp    DEFAULT CURRENT_TIMESTAMP,
    update_time         timestamp    DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE placement_location IS '点位：器材保护的区域，带责任人';

-- ------------------------------------------------------------
-- 供应商
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS supplier (
    id                    bigserial PRIMARY KEY,
    supplier_code         varchar(50)  NOT NULL UNIQUE,
    name                  varchar(100) NOT NULL,
    contact_person        varchar(50),
    phone                 varchar(20),
    email                 varchar(100),
    address               varchar(200),
    credit_rating         char(1)      DEFAULT 'B',   -- A优秀 B良好 C一般 D较差
    status                smallint     DEFAULT 1,     -- 1合作中 2已终止 3审核中
    delivery_on_time_rate numeric(5, 2),              -- 交付准时率(%)
    deleted               smallint     DEFAULT 0,
    create_time           timestamp    DEFAULT CURRENT_TIMESTAMP,
    update_time           timestamp    DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE supplier IS '消防器材供应商';

-- ------------------------------------------------------------
-- 采购申请：意图表达，尚未承诺金额
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS purchase_request (
    id                 bigserial PRIMARY KEY,
    request_no         varchar(50) NOT NULL UNIQUE,
    model_id           bigint      NOT NULL,
    quantity           integer     NOT NULL DEFAULT 1,
    reason             smallint    NOT NULL DEFAULT 1,   -- 1补库 2新增点位 3报废替换
    target_location_id bigint,
    status             smallint    NOT NULL DEFAULT 10,  -- 10待审批 20已批准 30已驳回 40已转采购单
    applicant_id       bigint,
    approver_id        bigint,
    approved_at        timestamp,
    reject_reason      varchar(500),
    source             varchar(20) DEFAULT 'MANUAL',     -- MANUAL/AGENT/SCHEDULED
    remark             varchar(500),
    deleted            smallint    DEFAULT 0,
    create_time        timestamp   DEFAULT CURRENT_TIMESTAMP,
    update_time        timestamp   DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_purchase_request_status ON purchase_request (status);
COMMENT ON TABLE purchase_request IS '采购申请：批准后才允许转采购单';

-- ------------------------------------------------------------
-- 采购单
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS purchase_order (
    id                     bigserial PRIMARY KEY,
    order_number           varchar(50) NOT NULL UNIQUE,
    request_id             bigint,
    supplier_id            bigint,
    total_amount           numeric(12, 2) DEFAULT 0.00,
    status                 smallint    DEFAULT 10,       -- 10待审核 20已审核 30采购中 40已入库 50已取消
    order_time             timestamp   DEFAULT CURRENT_TIMESTAMP,
    expected_delivery_date date,
    actual_delivery_date   date,
    created_by             bigint,
    idempotency_key        varchar(64) UNIQUE,           -- Agent 重试防重复下单
    remark                 varchar(500),
    deleted                smallint    DEFAULT 0,
    create_time            timestamp   DEFAULT CURRENT_TIMESTAMP,
    update_time            timestamp   DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE purchase_order IS '采购单：idempotency_key 承担 Agent 重试幂等';

-- ------------------------------------------------------------
-- 采购单明细
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS order_detail (
    id               bigserial PRIMARY KEY,
    order_id         bigint NOT NULL,
    model_id         bigint NOT NULL,
    quantity         integer NOT NULL DEFAULT 1,
    unit_price       numeric(10, 2) NOT NULL DEFAULT 0.00,
    subtotal         numeric(12, 2) NOT NULL DEFAULT 0.00,
    inbound_quantity integer NOT NULL DEFAULT 0,   -- 已实体化入库数量
    remark           varchar(200),
    deleted          smallint  DEFAULT 0,
    create_time      timestamp DEFAULT CURRENT_TIMESTAMP,
    update_time      timestamp DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_order_detail_order ON order_detail (order_id);
COMMENT ON TABLE order_detail IS '采购单明细';

-- ------------------------------------------------------------
-- 物流
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS logistics (
    id                     bigserial PRIMARY KEY,
    order_id               bigint NOT NULL,
    logistics_company      varchar(100),
    tracking_number        varchar(100),
    ship_time              timestamp,
    estimated_arrival_time timestamp,
    actual_arrival_time    timestamp,
    status                 smallint DEFAULT 1,   -- 1待发货 2运输中 3已签收 4异常
    receiver               varchar(100),
    remark                 varchar(500),
    deleted                smallint DEFAULT 0,
    create_time            timestamp DEFAULT CURRENT_TIMESTAMP,
    update_time            timestamp DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_logistics_order ON logistics (order_id);
COMMENT ON TABLE logistics IS '采购履约物流';

-- ------------------------------------------------------------
-- 巡检记录：不改变状态，只留痕
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS inspection_record (
    id           bigserial PRIMARY KEY,
    item_id      bigint      NOT NULL,
    inspector_id bigint,
    inspected_at timestamp   NOT NULL,
    result       smallint    NOT NULL DEFAULT 1,  -- 1正常 2异常
    anomaly_desc varchar(500),
    photo_path   varchar(300),
    source       varchar(20) DEFAULT 'MANUAL',    -- MANUAL / AGENT_DRAFT
    todo_id      bigint,
    deleted      smallint    DEFAULT 0,
    create_time  timestamp   DEFAULT CURRENT_TIMESTAMP,
    update_time  timestamp   DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_inspection_record_item_time ON inspection_record (item_id, inspected_at);
COMMENT ON TABLE inspection_record IS '巡检记录';

-- ------------------------------------------------------------
-- 维保记录
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS maintenance_record (
    id               bigserial PRIMARY KEY,
    item_id          bigint    NOT NULL,
    maintenance_type smallint  NOT NULL DEFAULT 1,  -- 1充装 2换件 3试压 4其他
    performed_at     timestamp NOT NULL,
    vendor           varchar(100),
    cost             numeric(10, 2),
    next_due_at      date,
    report_path      varchar(300),
    operator_id      bigint,
    deleted          smallint  DEFAULT 0,
    create_time      timestamp DEFAULT CURRENT_TIMESTAMP,
    update_time      timestamp DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_maintenance_record_item_time ON maintenance_record (item_id, performed_at);
COMMENT ON TABLE maintenance_record IS '维保记录';

-- ------------------------------------------------------------
-- 履历事件：一台器材的全部历史
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS lifecycle_event (
    id           bigserial PRIMARY KEY,
    item_id      bigint      NOT NULL,
    event_type   varchar(30) NOT NULL,  -- CREATED/INBOUND/ENABLED/TRANSFERRED/INSPECTED/MAINTAINED/SCRAPPED
    from_status  smallint,
    to_status    smallint,
    occurred_at  timestamp   NOT NULL,
    operator_id  bigint,
    related_id   bigint,
    related_type varchar(30),
    detail       text,                  -- 事件详情快照(JSON)
    create_time  timestamp DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_lifecycle_event_item_time ON lifecycle_event (item_id, occurred_at);
COMMENT ON TABLE lifecycle_event IS '器材履历事件流：不可修改';

-- ------------------------------------------------------------
-- 用户（user 是 PostgreSQL 保留字，故命名为 app_user）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS app_user (
    id          bigserial PRIMARY KEY,
    username    varchar(50)  NOT NULL UNIQUE,
    password    varchar(100) NOT NULL,
    real_name   varchar(50),
    role        varchar(50)  DEFAULT 'inspector',  -- admin/safety_officer/inspector/purchaser
    department  varchar(50)  DEFAULT '安全部',
    phone       varchar(20),
    email       varchar(100),
    status      smallint     DEFAULT 1,            -- 1正常 2禁用
    deleted     smallint     DEFAULT 0,
    create_time timestamp    DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp    DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE app_user IS '系统用户；表名避开 PostgreSQL 保留字 user';

-- ------------------------------------------------------------
-- Agent 写操作审计：AI 写入必须可追责
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS audit_log (
    id                bigserial PRIMARY KEY,
    user_id           bigint,
    thread_id         varchar(100),
    agent_name        varchar(50),
    tool_name         varchar(100) NOT NULL,
    args_json         text,                      -- 工具参数快照(JSON)
    result_summary    varchar(500),
    approval_required smallint DEFAULT 0,
    approved_by       bigint,
    approved_at       timestamp,
    idempotency_key   varchar(64),
    created_at        timestamp DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_audit_log_user_time ON audit_log (user_id, created_at);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS message_id varchar(100);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS tool_call_id varchar(100);
CREATE INDEX IF NOT EXISTS idx_audit_log_tool ON audit_log (tool_name);
CREATE INDEX IF NOT EXISTS idx_audit_log_thread ON audit_log (thread_id);
COMMENT ON TABLE audit_log IS 'Agent 写操作审计';

-- ------------------------------------------------------------
-- 待办（P2 引入）：主动巡检的落点，不做消息推送
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS todo (
    id           bigserial PRIMARY KEY,
    item_id      bigint      NOT NULL,
    todo_type    varchar(20) NOT NULL,   -- INSPECTION/MAINTENANCE/SCRAP
    due_date     date        NOT NULL,
    alert_window smallint,               -- 30/15/7，超期后为 NULL
    priority     smallint    NOT NULL DEFAULT 3,
    status       smallint    NOT NULL DEFAULT 0,  -- 0待处理 1已处理
    source       varchar(20) DEFAULT 'SCHEDULED',
    handled_at   timestamp,
    handled_by   bigint,
    deleted      smallint    DEFAULT 0,
    create_time  timestamp   DEFAULT CURRENT_TIMESTAMP,
    update_time  timestamp   DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_todo_item_type_due UNIQUE (item_id, todo_type, due_date)
);
CREATE INDEX IF NOT EXISTS idx_todo_status_due ON todo (status, due_date);
CREATE INDEX IF NOT EXISTS idx_todo_priority ON todo (priority);
COMMENT ON TABLE todo IS '器材待办：同一器材同类型同到期日只允许一条';

-- ------------------------------------------------------------
-- 器材编号序列：FE-{年份}-{四位序号}
-- 起始值避开演示数据的 0001~0012，续号即可
-- ------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS equipment_no_seq START WITH 13;

-- ------------------------------------------------------------
-- 单号序列：采购申请 PR-{年}-{四位}，采购单 PO-{年}-{四位}
-- ------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS purchase_request_no_seq START WITH 1;
CREATE SEQUENCE IF NOT EXISTS purchase_order_no_seq START WITH 1;
