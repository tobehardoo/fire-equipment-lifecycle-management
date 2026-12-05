package com.firesafety.service;

import com.firesafety.common.enums.FacilityCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

    public PublicDisplayService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Scene sampleScene() {
        List<String> names = buildings();
        int columns = Math.max(1, (int) Math.ceil(Math.sqrt(names.size())));
        int rows = Math.max(1, (int) Math.ceil((double) names.size() / columns));
        List<SceneBuilding> entries = new ArrayList<>();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int hash = name.hashCode() & Integer.MAX_VALUE;
            double x = (index % columns - (columns - 1) / 2.0) * 18;
            double z = (index / columns - (rows - 1) / 2.0) * 18;
            entries.add(new SceneBuilding(name, name, x, z, 8 + hash % 3, 7 + (hash / 3) % 3,
                    10 + (hash / 9) % 6 * 2));
        }
        return new Scene("sample", "sample-v1-" + Integer.toHexString(names.hashCode()), entries, null);
    }

    public Scene publishedScene(SceneCompositionService.Publication publication) {
        List<SceneBuilding> entries = publication.bindings().stream()
                .map(item -> new SceneBuilding(item.building(), item.building(), item.x(), item.z(), 8, 8, 10))
                .toList();
        return new Scene("published", "release-" + publication.id(), entries,
                new PublishedModel(publication.sceneType(), publication.bindings(),
                        "/api/public-display/model?publicationId=" + publication.id()));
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

        jdbc.query("""
                SELECT BTRIM(l.building) AS building, s.category, COUNT(*) AS amount
                FROM facility_system s JOIN placement_location l ON l.id=s.location_id
                WHERE l.deleted=0 AND NULLIF(BTRIM(l.building),'') IS NOT NULL
                GROUP BY BTRIM(l.building), s.category
                """, row -> {
            MutableBuilding building = byName.get(row.getString("building"));
            if (building != null) {
                FacilityCategory category = FacilityCategory.fromCode(row.getString("category"));
                String code = category == null ? FacilityCategory.OTHER.code() : category.code();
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

        long unresolvedAreas = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT impact.area_id)
                FROM facility_case_impact impact JOIN facility_case c ON c.id=impact.case_id
                WHERE impact.status <> 'RESTORED' AND c.status NOT IN ('CLOSED','CANCELLED')
                """, Long.class);
        List<BuildingMetrics> buildings = byName.values().stream().map(MutableBuilding::snapshot).toList();
        long facilitySystems = buildings.stream().mapToLong(BuildingMetrics::facilitySystems).sum();
        long inspected = buildings.stream().mapToLong(item -> item.inspection().completed()).sum();
        long due = buildings.stream().mapToLong(item -> item.inspection().pending()).sum();
        return new Metrics(OffsetDateTime.now(), new CampusMetrics(buildings.size(), facilitySystems,
                unresolvedAreas, new InspectionProgress(inspected, due)), buildings);
    }

    private List<String> buildings() {
        return jdbc.queryForList(BUILDINGS, String.class);
    }

    private static final class MutableBuilding {
        private final String key;
        private final Map<String, Long> facilities = new HashMap<>();
        private final Set<Long> due = new HashSet<>();
        private final Set<Long> completed = new HashSet<>();

        private MutableBuilding(String key) { this.key = key; }

        private BuildingMetrics snapshot() {
            long pending = due.stream().filter(item -> !completed.contains(item)).count();
            List<FacilityCount> categories = FacilityCategory.options().stream()
                    .filter(option -> facilities.getOrDefault(option.code(), 0L) > 0)
                    .map(option -> new FacilityCount(option.code(), option.label(), facilities.get(option.code())))
                    .toList();
            return new BuildingMetrics(key, facilities.values().stream().mapToLong(Long::longValue).sum(),
                    categories, new InspectionProgress(completed.size(), pending));
        }
    }

    public record Scene(String source, String version, List<SceneBuilding> buildings, PublishedModel model) {}
    public record PublishedModel(String sceneType, List<SceneCompositionService.Binding> bindings,
                                 String modelUrl) {}
    public record SceneBuilding(String key, String label, double x, double z, double width, double depth,
                                double height) {}
    public record Metrics(OffsetDateTime updatedAt, CampusMetrics campus, List<BuildingMetrics> buildings) {}
    public record CampusMetrics(long buildingCount, long facilitySystems, long unresolvedAreas,
                                InspectionProgress inspection) {}
    public record BuildingMetrics(String key, long facilitySystems, List<FacilityCount> categories,
                                  InspectionProgress inspection) {}
    public record FacilityCount(String code, String label, long count) {}
    public record InspectionProgress(long completed, long pending) {}
}
