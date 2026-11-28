package com.firesafety.service;

import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class EquipmentStockImport {
    private final NamedParameterJdbcTemplate jdbc;
    private final LifecycleEventService events;

    public EquipmentStockImport(NamedParameterJdbcTemplate jdbc, LifecycleEventService events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    public byte[] template() throws IOException {
        return EquipmentWorkbook.template();
    }

    public Preview preview(byte[] input) {
        return toPreview(validate(input));
    }

    @Transactional
    public int importValidated(byte[] input) {
        var rows = validate(input);
        if (rows.stream().anyMatch(row -> !row.errors().isEmpty())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件仍有校验错误，请重新预览并修正后再导入");
        }
        LocalDate today = LocalDate.now();
        for (var row : rows) {
            var model = row.model();
            boolean located = row.location() != null;
            var status = located ? EquipmentStatusEnum.IN_USE : EquipmentStatusEnum.IN_STOCK;
            Long id = jdbc.getJdbcTemplate().query("""
                    INSERT INTO equipment_item(equipment_no, model_id, serial_no, status, location_id, produced_at,
                                               expire_at, next_inspection_at, next_maintenance_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (equipment_no) DO NOTHING RETURNING id
                    """, result -> result.next() ? result.getLong(1) : null,
                    row.input().equipmentNo(), model.id(), row.input().serialNo().isBlank() ? null : row.input().serialNo(),
                    status.getCode(), row.location(), row.production(), row.production().plusYears(model.life()),
                    located && model.inspection() > 0 ? today : null,
                    located && model.maintenance() != null && model.maintenance() > 0 ? today : null);
            if (id == null) {
                throw new BusinessException(ResultCode.DATA_EXISTS,
                        "第 " + row.input().row() + " 行器材编号已存在，请刷新预览");
            }
            events.record(id, LifecycleEventTypeEnum.CREATED, null, status,
                    Map.of("source", "EXCEL_IMPORT", "row", row.input().row()));
        }
        return rows.size();
    }

    private List<CheckedRow> validate(byte[] input) {
        var rows = EquipmentWorkbook.read(input);
        var counts = rows.stream().collect(Collectors.groupingBy(EquipmentWorkbook.RowData::equipmentNo, Collectors.counting()));
        var existing = new HashSet<>(jdbc.queryForList("SELECT equipment_no FROM equipment_item WHERE equipment_no IN (:codes)",
                Map.of("codes", counts.keySet()), String.class));
        Map<String, Model> models = jdbc.getJdbcTemplate().query("""
                SELECT id, model_code, inspection_cycle_days, maintenance_cycle_days, service_life_years
                FROM equipment_model WHERE deleted = 0
                """, (result, index) -> new Model(result.getLong("id"), result.getString("model_code"),
                result.getInt("inspection_cycle_days"), result.getObject("maintenance_cycle_days", Integer.class),
                result.getInt("service_life_years"))).stream().collect(Collectors.toMap(Model::code, Function.identity()));
        var locations = jdbc.getJdbcTemplate().query("SELECT id, location_code FROM placement_location WHERE deleted = 0",
                (result, index) -> Map.entry(result.getString("location_code"), result.getLong("id")))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        LocalDate today = LocalDate.now();

        return rows.stream().map(row -> {
            var errors = new ArrayList<>(row.errors());
            String number = row.equipmentNo();
            if (number.isBlank() || number.length() > 50 || number.chars().anyMatch(Character::isISOControl)) {
                errors.add("器材编号必填，且不得超过 50 个字符或含控制字符");
            } else if (counts.get(number) > 1 || existing.contains(number)) {
                errors.add("器材编号重复");
            }
            Model model = models.get(row.modelCode());
            if (model == null || model.life() < 1) {
                errors.add("型号不存在或未配置有效的使用年限");
            }
            Long location = locations.get(row.locationCode());
            if (!row.locationCode().isBlank() && location == null) {
                errors.add("点位编码不存在");
            }
            if (row.serialNo().length() > 100) {
                errors.add("出厂序列号不得超过 100 个字符");
            }
            LocalDate production = null;
            try {
                production = LocalDate.parse(row.producedAt());
                if (production.isAfter(today) || production.getYear() < 1900) {
                    errors.add("请填写有效且不晚于今天的生产日期");
                } else if (model != null && production.plusYears(model.life()).isBefore(today)) {
                    errors.add("已超过型号使用年限，请先核对生产日期和处置状态");
                }
            } catch (DateTimeParseException error) {
                errors.add("生产日期必填，格式为 YYYY-MM-DD");
            }
            return new CheckedRow(row, model, location, production, List.copyOf(errors));
        }).toList();
    }

    private Preview toPreview(List<CheckedRow> rows) {
        var summaries = rows.stream().map(row -> new RowPreview(row.input().row(), row.input().equipmentNo(),
                row.input().modelCode(), row.input().locationCode(), row.input().producedAt(), row.errors())).toList();
        long valid = rows.stream().filter(row -> row.errors().isEmpty()).count();
        return new Preview(summaries, valid, rows.size() - valid);
    }

    private record Model(long id, String code, int inspection, Integer maintenance, int life) {
    }

    private record CheckedRow(EquipmentWorkbook.RowData input, Model model, Long location, LocalDate production,
                              List<String> errors) {
    }

    public record RowPreview(int row, String equipmentNo, String modelCode, String locationCode, String producedAt,
                             List<String> errors) {
    }

    public record Preview(List<RowPreview> rows, long valid, long invalid) {
    }
}
