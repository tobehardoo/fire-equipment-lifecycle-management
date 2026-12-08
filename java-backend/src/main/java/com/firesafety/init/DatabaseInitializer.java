package com.firesafety.init;

import com.firesafety.auth.SystemAccessMigration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 数据库初始化器。
 *
 * <p>职责只有两件：执行 {@code db/schema.sql} 建表，以及可选的演示数据播种。
 *
 * <p>PostgreSQL 没有 {@code createDatabaseIfNotExist} 这类连接参数，数据库与角色
 * 必须预先创建（见 application.yml 注释），这里只负责库内的表结构与数据。
 *
 * <p>播种只在型号表为空时执行一次，重启不会重复插入；单条插入同时带
 * {@code ON CONFLICT DO NOTHING}，即使唯一键冲突也不会中断启动。
 */
@Component("databaseInitializer")
public class DatabaseInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    /** 演示账号统一密码：123456 */
    private static final String SAMPLE_PASSWORD_HASH =
            "$2a$10$EixZaYVK1fsbw1ZfbX3OXePaWxn96p36WQoeG6Lruj3vjPGga31lW";

    private static final List<String> SCHEMA_LOCATIONS = List.of("db/schema.sql", "db/enterprise.sql",
            "db/remediation.sql", "db/coverage.sql", "db/purchase-receipt.sql",
            "db/facility-topology.sql", "db/facility-operations.sql", "db/system-access.sql",
            "db/scene-model-assets.sql", "db/scene-composition.sql", "db/scene-floor.sql",
            "db/scene-minio.sql", "db/spatial-hierarchy.sql");

    private final JdbcTemplate jdbcTemplate;
    private final DataSource dataSource;
    private final SystemAccessMigration accessMigration;

    @Value("${firesafety.init.enabled:true}")
    private boolean initEnabled;

    @Value("${firesafety.init.insert-sample-data:false}")
    private boolean insertSampleData;

    public DatabaseInitializer(JdbcTemplate jdbcTemplate, DataSource dataSource, SystemAccessMigration accessMigration) {
        this.jdbcTemplate = jdbcTemplate;
        this.dataSource = dataSource;
        this.accessMigration = accessMigration;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!initEnabled) {
            log.info("数据初始化已禁用，跳过");
            return;
        }

        log.info("========== 开始数据库初始化 ==========");
        try {
            applySchema();
            if (insertSampleData) {
                seedSampleData();
                seedFacilityTopology();
            }
            accessMigration.initialize();
            log.info("========== 数据库初始化完成 ==========");
        } catch (Exception e) {
            log.error("数据库初始化失败: {}", e.getMessage(), e);
            throw new IllegalStateException("数据库和权限迁移未完成，停止启动", e);
        }
    }

    /**
     * 执行建表脚本。脚本本身是幂等的（CREATE TABLE IF NOT EXISTS）。
     */
    private void applySchema() {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
        populator.setSqlScriptEncoding("UTF-8");
        SCHEMA_LOCATIONS.forEach(path -> populator.addScript(new ClassPathResource(path)));
        populator.execute(dataSource);
        log.info("表结构已就绪（{}）", SCHEMA_LOCATIONS);
    }

    private void seedFacilityTopology() {
        var populator = new ResourceDatabasePopulator(new ClassPathResource("db/facility-topology-demo.sql"));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }

    /**
     * 播种演示数据：只在型号表为空时执行，避免重复。
     */
    private void seedSampleData() {
        Long modelCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM equipment_model", Long.class);
        if (modelCount != null && modelCount > 0) {
            log.info("检测到已有型号数据（{} 条），跳过演示数据播种", modelCount);
            return;
        }

        seedUsers();
        seedSuppliers();
        seedModels();
        seedLocations();
        seedItems();

        log.info("演示数据播种完成：4 名用户、3 家供应商、6 个型号、4 个点位、12 台器材");
    }

    private void seedUsers() {
        String[][] users = {
                {"admin", "系统管理员", "admin", "安全部"},
                {"safety01", "陈立", "safety_officer", "安全部"},
                {"inspect01", "周敏", "inspector", "安全部"},
                {"buyer01", "李伟", "purchaser", "采购部"}
        };
        for (String[] u : users) {
            jdbcTemplate.update(
                    "INSERT INTO app_user (username, password, real_name, role, department, phone, email, status) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, 1) "
                            + "ON CONFLICT (username) DO NOTHING",
                    u[0], SAMPLE_PASSWORD_HASH, u[1], u[2], u[3], "13800000000", u[0] + "@example.com");
        }
    }

    private void seedSuppliers() {
        insertSupplier("SUP-001", "华东消防器材有限公司", "张建国", "A", "98.50");
        insertSupplier("SUP-002", "江海消防设备制造有限公司", "刘海涛", "B", "91.20");
        insertSupplier("SUP-003", "安泰消防科技有限公司", "王雪梅", "A", "96.80");
    }

    private void insertSupplier(String code, String name, String contact, String credit, String onTimeRate) {
        jdbcTemplate.update(
                "INSERT INTO supplier (supplier_code, name, contact_person, phone, email, address, "
                        + "credit_rating, status, delivery_on_time_rate) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?) "
                        + "ON CONFLICT (supplier_code) DO NOTHING",
                code, name, contact, "021-6000" + code.substring(code.length() - 3),
                code.toLowerCase() + "@example.com", "上海市浦东新区消防产业园", credit,
                new java.math.BigDecimal(onTimeRate));
    }

    private void seedModels() {
        // code, name, category, spec, inspectionCycleDays, maintenanceCycleDays, serviceLifeYears, pressureTest
        insertModel("MEM-001", "手提式干粉灭火器 MFZ/ABC4", "灭火器", "4kg ABC 干粉", 365, 1825, 10, 0);
        insertModel("MEM-002", "室内消火栓 SN65", "消火栓", "DN65 单阀单出口", 365, 0, 15, 0);
        insertModel("DET-001", "点型光电感烟探测器 JTY-GD", "火灾探测", "独立式 9V 供电", 180, 0, 12, 0);
        insertModel("LGT-001", "消防应急照明灯 XF-ZFZD-E3W", "应急照明", "3W 持续型", 180, 365, 5, 0);
        insertModel("DOR-001", "常闭防火门（含闭门器）", "防火门", "甲级 1200x2100", 180, 365, 10, 0);
        insertModel("MSK-001", "过滤式消防自救呼吸器 TZL30", "防烟面罩", "一次性使用", 1095, 0, 3, 0);
    }

    private void insertModel(String code, String name, String category, String spec,
                             int inspectionCycleDays, int maintenanceCycleDays,
                             int serviceLifeYears, int pressureTest) {
        jdbcTemplate.update(
                "INSERT INTO equipment_model (model_code, name, category, specification, unit, "
                        + "purchase_price, supplier_id, inspection_cycle_days, maintenance_cycle_days, "
                        + "service_life_years, requires_pressure_test, description) "
                        + "VALUES (?, ?, ?, ?, '台', ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (model_code) DO NOTHING",
                code, name, category, spec, priceOf(category),
                supplierIdOf("SUP-001"),
                inspectionCycleDays,
                maintenanceCycleDays > 0 ? maintenanceCycleDays : null,
                serviceLifeYears, pressureTest,
                "演示数据，周期按常规管理要求配置");
    }

    private java.math.BigDecimal priceOf(String category) {
        switch (category) {
            case "灭火器":
                return new java.math.BigDecimal("128.00");
            case "消火栓":
                return new java.math.BigDecimal("460.00");
            case "火灾探测":
                return new java.math.BigDecimal("180.00");
            case "应急照明":
                return new java.math.BigDecimal("95.00");
            case "防火门":
                return new java.math.BigDecimal("1580.00");
            default:
                return new java.math.BigDecimal("56.00");
        }
    }

    private void seedLocations() {
        insertLocation("A-1F-东", "1号楼1层东侧大厅", "1号楼", "1F", "东侧", "灭火器,应急照明");
        insertLocation("A-3F-走廊", "1号楼3层走廊", "1号楼", "3F", "走廊", "灭火器,火灾探测");
        insertLocation("B-1F-配电室", "2号楼1层配电室", "2号楼", "1F", "配电室", "灭火器,防火门");
        insertLocation("B-2F-车间", "2号楼2层生产车间", "2号楼", "2F", "生产车间", "灭火器,消火栓,应急照明,防烟面罩");
    }

    private void insertLocation(String code, String name, String building, String floor,
                                String area, String required) {
        jdbcTemplate.update(
                "INSERT INTO placement_location (location_code, name, building, floor, area, "
                        + "category_required, description) VALUES (?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (location_code) DO NOTHING",
                code, name, building, floor, area, required, "演示点位");
    }

    /**
     * 播种器材个体，覆盖六种阶段，并刻意制造超期与三档临期数据，
     * 供到期引擎与主动巡检在 P2 阶段直接演示。
     */
    private void seedItems() {
        LocalDate today = LocalDate.now();

        // 在用：已超期
        insertItem("FE-2026-0001", "MEM-001", "SN-A0001", 30, "A-1F-东",
                today.minusYears(3), today.minusDays(5), today.plusDays(120));
        // 在用：7 天档
        insertItem("FE-2026-0002", "MEM-001", "SN-A0002", 30, "A-3F-走廊",
                today.minusYears(2), today.plusDays(3), today.plusDays(400));
        // 在用：15 天档
        insertItem("FE-2026-0003", "MEM-001", "SN-A0003", 30, "B-1F-配电室",
                today.minusYears(4), today.plusDays(12), today.plusDays(300));
        // 在用：30 天档
        insertItem("FE-2026-0004", "MEM-001", "SN-A0004", 30, "B-2F-车间",
                today.minusYears(1), today.plusDays(25), today.plusDays(200));
        // 在用：正常
        insertItem("FE-2026-0005", "MEM-002", "SN-H0001", 30, "B-2F-车间",
                today.minusYears(7), today.plusDays(80), today.plusDays(500));
        insertItem("FE-2026-0006", "DET-001", "SN-D0001", 30, "A-3F-走廊",
                today.minusYears(2), today.plusDays(45), today.plusDays(600));
        // 在用：已超期 40 天
        insertItem("FE-2026-0007", "LGT-001", "SN-L0001", 30, "A-1F-东",
                today.minusYears(4), today.minusDays(40), today.plusDays(90));
        // 维保中
        insertItem("FE-2026-0008", "DOR-001", "SN-R0001", 40, "B-1F-配电室",
                today.minusYears(6), null, today.plusDays(30));
        // 在库（未启用，无点位）
        insertItem("FE-2026-0009", "MSK-001", "SN-M0001", 20, null,
                today.minusYears(1), null, null);
        // 待入库
        insertItem("FE-2026-0010", "MEM-001", "SN-A0010", 10, null,
                today.minusMonths(1), null, null);
        // 待报废：已超使用年限
        insertItem("FE-2026-0011", "MEM-001", "SN-A0011", 50, "B-2F-车间",
                today.minusYears(11), null, null);
        // 已报废
        insertItem("FE-2026-0012", "LGT-001", "SN-L0002", 60, null,
                today.minusYears(6), null, null);
    }

    /**
     * 插入一台器材。到期日按型号使用年限从出厂日推算。
     *
     * @param nextInspectionAt 下次检验日，null 表示尚未启用
     * @param nextMaintenanceAt 下次维保日，null 表示无需或尚未启用
     */
    private void insertItem(String equipmentNo, String modelCode, String serialNo, int status,
                            String locationCode, LocalDate producedAt,
                            LocalDate nextInspectionAt, LocalDate nextMaintenanceAt) {
        Long modelId = modelIdOf(modelCode);
        Integer lifeYears = jdbcTemplate.queryForObject(
                "SELECT service_life_years FROM equipment_model WHERE model_code = ?",
                Integer.class, modelCode);
        LocalDate expireAt = producedAt.plusYears(lifeYears == null ? 10 : lifeYears);
        Long locationId = locationCode == null ? null : locationIdOf(locationCode);
        LocalDateTime enabledAt = status >= 30 && status != 60 ? producedAt.atTime(9, 0) : null;

        jdbcTemplate.update(
                "INSERT INTO equipment_item (equipment_no, model_id, serial_no, status, location_id, "
                        + "supplier_id, purchase_order_id, produced_at, enabled_at, expire_at, "
                        + "next_inspection_at, next_maintenance_at, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, 0) "
                        + "ON CONFLICT (equipment_no) DO NOTHING",
                equipmentNo, modelId, serialNo, status, locationId,
                supplierIdOf("SUP-001"), producedAt, enabledAt, expireAt,
                nextInspectionAt, nextMaintenanceAt);
    }

    private Long modelIdOf(String modelCode) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM equipment_model WHERE model_code = ?", Long.class, modelCode);
    }

    private Long locationIdOf(String locationCode) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM placement_location WHERE location_code = ?", Long.class, locationCode);
    }

    private Long supplierIdOf(String supplierCode) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM supplier WHERE supplier_code = ?", Long.class, supplierCode);
    }
}
