package com.firesafety.service;

import com.firesafety.common.enums.ComplianceRisk;
import com.firesafety.common.enums.FacilityCategory;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.Todo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Anonymous projections only: no point codes, staff, cases, approvals or evidence. */
@Service
public class PublicDisplayService {
    private static final String BUILDINGS = """
            SELECT DISTINCT BTRIM(building) AS building FROM placement_location
            WHERE deleted=0 AND NULLIF(BTRIM(building),'') IS NOT NULL
            ORDER BY building
            """;
    private final JdbcTemplate jdbc;
    private final boolean maskLocationLabels;

    public PublicDisplayService(JdbcTemplate jdbc) {
        this(jdbc, true);
    }

    @Autowired
    public PublicDisplayService(JdbcTemplate jdbc,
                                @Value("${firesafety.public-display.mask-location-labels:true}") boolean maskLocationLabels) {
        this.jdbc = jdbc;
        this.maskLocationLabels = maskLocationLabels;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Scene sampleScene() {
        List<String> names = buildings();
        Map<String, String> regions = buildingRegions();
        int columns = Math.max(1, (int) Math.ceil(Math.sqrt(names.size())));
        int rows = Math.max(1, (int) Math.ceil((double) names.size() / columns));
        List<SceneBuilding> entries = new ArrayList<>();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int hash = name.hashCode() & Integer.MAX_VALUE;
            double x = (index % columns - (columns - 1) / 2.0) * 18;
            double z = (index / columns - (rows - 1) / 2.0) * 18;
            entries.add(new SceneBuilding(name, name, x, z, 8 + hash % 3, 7 + (hash / 3) % 3,
                    10 + (hash / 9) % 6 * 2, regions.getOrDefault(name, "")));
        }
        return new Scene("sample", "sample-v1-" + Integer.toHexString(names.hashCode()), entries, null, List.of());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Scene publishedScene(SceneCompositionService.Publication publication) {
        Map<String, String> regions = buildingRegions();
        List<SceneBuilding> entries = publication.bindings().stream()
                .map(item -> new SceneBuilding(item.building(), item.building(), item.x(), item.z(), 8, 8, 10,
                        regions.getOrDefault(item.building(), "")))
                .toList();
        Map<Long, String[]> locationLabels = maskLocationLabels ? Map.of() : loadPublicLocationLabels();
        List<SceneFloor> floors = publication.floorBindings() == null ? List.of()
                : publication.floorBindings().stream()
                .map(floorItem -> {
                    String modelUrl = floorItem.assetId() == null ? null
                            : "/api/public-display/floor-model?publicationId=" + publication.id()
                            + "&building=" + encodeParam(floorItem.building())
                            + "&floor=" + encodeParam(floorItem.floor());
                    List<SceneFloorMarker> markers = new ArrayList<>();
                    if (floorItem.markers() != null) {
                        int seq = 0;
                        for (var m : floorItem.markers()) {
                            seq++;
                            if (maskLocationLabels) {
                                markers.add(new SceneFloorMarker(m.locationId(),
                                        "消防点位 #" + String.format("%02d", seq), "",
                                        m.x(), m.y(), m.z()));
                            } else {
                                String[] meta = locationLabels.getOrDefault(m.locationId(),
                                        new String[]{"点位 #" + m.locationId(), ""});
                                markers.add(new SceneFloorMarker(m.locationId(), meta[0], meta[1],
                                        m.x(), m.y(), m.z()));
                            }
                        }
                    }
                    return new SceneFloor(floorItem.building(), floorItem.floor(), floorItem.label(),
                            modelUrl, List.copyOf(markers));
                })
                .toList();
        return new Scene("published", "release-" + publication.id(), entries,
                new PublishedModel(publication.sceneType(), publication.bindings(),
                        "/api/public-display/model?publicationId=" + publication.id()),
                floors);
    }

    private Map<Long, String[]> loadPublicLocationLabels() {
        Map<Long, String[]> labels = new HashMap<>();
        jdbc.query("""
                SELECT id, name, COALESCE(NULLIF(BTRIM(area),''),'') AS area
                FROM placement_location WHERE deleted=0
                """, row -> {
            labels.put(row.getLong("id"), new String[]{row.getString("name"), row.getString("area")});
        });
        return labels;
    }

    private static String encodeParam(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Metrics metrics() {
        return metrics(null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Metrics metrics(Set<String> publishedBuildings) {
        Map<String, MutableBuilding> byName = new LinkedHashMap<>();
        for (String name : buildings()) {
            if (publishedBuildings == null || publishedBuildings.contains(name)) {
                byName.put(name, new MutableBuilding(name));
            }
        }

        Map<Long, Set<String>> locationCategories = new HashMap<>();
        jdbc.query("""
                SELECT BTRIM(l.building) AS building, s.location_id, s.category, COUNT(*) AS amount
                FROM facility_system s JOIN placement_location l ON l.id=s.location_id
                WHERE l.deleted=0 AND NULLIF(BTRIM(l.building),'') IS NOT NULL
                GROUP BY BTRIM(l.building), s.location_id, s.category
                """, row -> {
            FacilityCategory category = FacilityCategory.fromCode(row.getString("category"));
            String code = category == null ? FacilityCategory.OTHER.code() : category.code();
            locationCategories.computeIfAbsent(row.getLong("location_id"), ignored -> new LinkedHashSet<>()).add(code);
            MutableBuilding building = byName.get(row.getString("building"));
            if (building != null) {
                building.facilities.merge(code, row.getLong("amount"), Long::sum);
            }
        });

        jdbc.query("""
                SELECT BTRIM(l.building) AS building, i.id AS item_id
                FROM equipment_item i JOIN placement_location l ON l.id=i.location_id
                WHERE i.deleted=0 AND l.deleted=0 AND i.status=30 AND NOT i.inspection_hold
                  AND i.next_inspection_at <= CURRENT_DATE
                  AND NULLIF(BTRIM(l.building),'') IS NOT NULL
                """, row -> {
            MutableBuilding building = byName.get(row.getString("building"));
            if (building != null) building.due.add(row.getLong("item_id"));
        });
        jdbc.query("""
                SELECT DISTINCT BTRIM(l.building) AS building, r.item_id
                FROM inspection_record r JOIN equipment_item i ON i.id=r.item_id
                JOIN placement_location l ON l.id=i.location_id
                WHERE r.deleted=0 AND i.deleted=0 AND l.deleted=0
                  AND r.inspected_at >= CURRENT_DATE AND r.inspected_at < CURRENT_DATE + INTERVAL '1 day'
                  AND NULLIF(BTRIM(l.building),'') IS NOT NULL
                """, row -> {
            MutableBuilding building = byName.get(row.getString("building"));
            if (building != null) building.completed.add(row.getLong("item_id"));
        });

        LocalDate today = LocalDate.now();
        jdbc.query("""
                SELECT BTRIM(l.building) AS building,
                       COALESCE(NULLIF(BTRIM(l.floor),''),'未标注楼层') AS floor,
                       l.id AS location_id,
                       i.status,
                       i.inspection_hold,
                       i.expire_at,
                       i.next_inspection_at,
                       i.next_maintenance_at
                FROM equipment_item i JOIN placement_location l ON l.id=i.location_id
                WHERE i.deleted=0 AND l.deleted=0 AND i.status <> 60
                  AND NULLIF(BTRIM(l.building),'') IS NOT NULL
                """, row -> {
            MutableBuilding building = byName.get(row.getString("building"));
            if (building == null) return;
            String floor = row.getString("floor");
            long locationId = row.getLong("location_id");
            boolean hold = row.getBoolean("inspection_hold");
            EquipmentItem item = new EquipmentItem();
            item.setStatus(row.getInt("status"));
            item.setLocationId(locationId);
            Date expireDate = row.getDate("expire_at");
            Date nextInspDate = row.getDate("next_inspection_at");
            Date nextMaintDate = row.getDate("next_maintenance_at");
            item.setExpireAt(expireDate == null ? null : expireDate.toLocalDate());
            item.setNextInspectionAt(nextInspDate == null ? null : nextInspDate.toLocalDate());
            item.setNextMaintenanceAt(nextMaintDate == null ? null : nextMaintDate.toLocalDate());
            String state = classifyEquipmentState(hold, item, today);
            building.recordEquipment(floor, locationId, state);
        });

        Long unresolvedAreasObj;
        if (publishedBuildings == null) {
            unresolvedAreasObj = jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT impact.area_id)
                    FROM facility_case_impact impact JOIN facility_case c ON c.id=impact.case_id
                    WHERE impact.status <> 'RESTORED' AND c.status NOT IN ('CLOSED','CANCELLED')
                    """, Long.class);
        } else if (publishedBuildings.isEmpty()) {
            unresolvedAreasObj = 0L;
        } else {
            String placeholders = String.join(",", publishedBuildings.stream().map(ignored -> "?").toList());
            unresolvedAreasObj = jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT impact.area_id)
                    FROM facility_case_impact impact
                    JOIN facility_case c ON c.id=impact.case_id
                    WHERE impact.status <> 'RESTORED' AND c.status NOT IN ('CLOSED','CANCELLED')
                      AND BTRIM(c.building) IN (""" + placeholders + ")",
                    Long.class, publishedBuildings.toArray());
        }
        long unresolvedAreas = unresolvedAreasObj == null ? 0L : unresolvedAreasObj;
        List<BuildingMetrics> buildings = byName.values().stream()
                .map(item -> item.snapshot(locationCategories))
                .toList();
        long facilitySystems = buildings.stream().mapToLong(BuildingMetrics::facilitySystems).sum();
        long inspected = buildings.stream().mapToLong(item -> item.inspection().completed()).sum();
        long due = buildings.stream().mapToLong(item -> item.inspection().pending()).sum();
        return new Metrics(OffsetDateTime.now(), new CampusMetrics(buildings.size(), facilitySystems,
                unresolvedAreas, new InspectionProgress(inspected, due)), buildings);
    }

    private List<String> buildings() {
        return jdbc.queryForList(BUILDINGS, String.class);
    }

    private Map<String, String> buildingRegions() {
        Map<String, String> map = new HashMap<>();
        jdbc.query("""
                SELECT BTRIM(b.name) AS building, COALESCE(MIN(r.name), '') AS region
                FROM site_building b
                LEFT JOIN site_region r ON r.id = b.region_id AND r.enabled = true
                WHERE b.enabled = true AND NULLIF(BTRIM(b.name), '') IS NOT NULL
                GROUP BY BTRIM(b.name)
                """, row -> { map.put(row.getString("building"), row.getString("region")); });
        return map;
    }

    static String classifyEquipmentState(boolean inspectionHold, EquipmentItem item, LocalDate today) {
        if (inspectionHold) return "abnormal";
        Integer status = item.getStatus();
        // 维保中(40)与待报废(50)不可计入正常/可用台数，避免虚增大屏正常统计。
        if (status != null && (status == 40 || status == 50)) return "abnormal";
        ComplianceRisk risk = ComplianceRisk.classify(item, today, Todo.ALERT_WINDOW_DAYS);
        if (risk == ComplianceRisk.OVER || risk == ComplianceRisk.AGED) return "overdue";
        if (risk == ComplianceRisk.DUE_SOON) return "dueSoon";
        return "normal";
    }

    private static final class MutableMarker {
        private final long locationId;
        private long total, normal, dueSoon, overdue, abnormal;

        private MutableMarker(long locationId) { this.locationId = locationId; }

        private void add(String state) {
            total++;
            switch (state) {
                case "abnormal" -> abnormal++;
                case "overdue" -> overdue++;
                case "dueSoon" -> dueSoon++;
                default -> normal++;
            }
        }

        private MarkerStatus snapshot(Map<Long, Set<String>> locationCategories) {
            String status = abnormal > 0 ? "abnormal"
                    : overdue > 0 ? "overdue"
                    : dueSoon > 0 ? "dueSoon"
                    : "normal";
            List<String> categories = List.copyOf(locationCategories.getOrDefault(locationId, Set.of()));
            return new MarkerStatus(locationId, status, total, normal, dueSoon, overdue, abnormal, categories);
        }
    }

    private static final class MutableFloor {
        private final String floor;
        private long total, normal, dueSoon, overdue, abnormal;
        private final Map<Long, MutableMarker> markers = new LinkedHashMap<>();

        private MutableFloor(String floor) { this.floor = floor; }

        private void add(long locationId, String state) {
            total++;
            switch (state) {
                case "abnormal" -> abnormal++;
                case "overdue" -> overdue++;
                case "dueSoon" -> dueSoon++;
                default -> normal++;
            }
            markers.computeIfAbsent(locationId, MutableMarker::new).add(state);
        }

        private FloorMetrics snapshot(Map<Long, Set<String>> locationCategories) {
            return new FloorMetrics(floor, total, normal, dueSoon, overdue, abnormal,
                    markers.values().stream().map(item -> item.snapshot(locationCategories)).toList());
        }
    }

    private static final class MutableBuilding {
        private final String key;
        private final Map<String, Long> facilities = new HashMap<>();
        private final Set<Long> due = new HashSet<>();
        private final Set<Long> completed = new HashSet<>();
        private final Map<String, MutableFloor> floors = new LinkedHashMap<>();

        private MutableBuilding(String key) { this.key = key; }

        private void recordEquipment(String floor, long locationId, String state) {
            floors.computeIfAbsent(floor, MutableFloor::new).add(locationId, state);
        }

        private BuildingMetrics snapshot(Map<Long, Set<String>> locationCategories) {
            long pending = due.stream().filter(item -> !completed.contains(item)).count();
            List<FacilityCount> categories = FacilityCategory.options().stream()
                    .filter(option -> facilities.getOrDefault(option.code(), 0L) > 0)
                    .map(option -> new FacilityCount(option.code(), option.label(), facilities.get(option.code())))
                    .toList();
            return new BuildingMetrics(key, facilities.values().stream().mapToLong(Long::longValue).sum(),
                    categories, new InspectionProgress(completed.size(), pending),
                    floors.values().stream().map(item -> item.snapshot(locationCategories)).toList());
        }
    }

    public record Scene(String source, String version, List<SceneBuilding> buildings, PublishedModel model,
                        List<SceneFloor> floors) {}
    public record PublishedModel(String sceneType, List<SceneCompositionService.Binding> bindings,
                                 String modelUrl) {}
    public record SceneBuilding(String key, String label, double x, double z, double width, double depth,
                                double height, String region) {}
    public record SceneFloorMarker(long locationId, String label, String area, double x, double y, double z) {}
    public record SceneFloor(String building, String floor, String label, String modelUrl,
                             List<SceneFloorMarker> markers) {}
    public record Metrics(OffsetDateTime updatedAt, CampusMetrics campus, List<BuildingMetrics> buildings) {}
    public record CampusMetrics(long buildingCount, long facilitySystems, long unresolvedAreas,
                                InspectionProgress inspection) {}
    public record MarkerStatus(long locationId, String status, long total, long normal, long dueSoon,
                               long overdue, long abnormal, List<String> facilityCategories) {}
    public record FloorMetrics(String floor, long total, long normal, long dueSoon, long overdue, long abnormal,
                               List<MarkerStatus> markers) {}
    public record BuildingMetrics(String key, long facilitySystems, List<FacilityCount> categories,
                                  InspectionProgress inspection, List<FloorMetrics> floors) {}
    public record FacilityCount(String code, String label, long count) {}
    public record InspectionProgress(long completed, long pending) {}
}
