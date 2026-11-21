package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.dto.PurchaseReceiveRequest;
import com.firesafety.dto.PurchaseRequestCreateRequest;
import com.firesafety.dto.TodoView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=true"})
class BusinessPostgresTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void dataSource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired
    private JdbcTemplate sql;
    @Autowired
    private PurchaseFlowService purchases;
    @Autowired
    private TodoService todos;
    @Autowired
    private InspectionService inspections;

    @Test
    void concurrentReceiptMaterializesEachUnitOnlyOnce() throws Exception {
        long buyer = userId("buyer01");
        var request = new PurchaseRequestCreateRequest();
        request.setApplicantId(buyer);
        request.setModelId(sql.queryForObject(
                "SELECT id FROM equipment_model WHERE model_code = 'MEM-001'", Long.class));
        request.setQuantity(2);
        request.setReason(1);
        var application = purchases.createRequest(request);
        purchases.approve(application.getId(), userId("safety01"));
        Long supplier = sql.queryForObject("SELECT id FROM supplier WHERE supplier_code = 'SUP-001'", Long.class);
        var order = purchases.convertToOrder(application.getId(), supplier, buyer);
        assertEquals(order.getId(), purchases.convertToOrder(application.getId(), supplier, buyer).getId());

        var line = purchases.lines(order.getId()).get(0);
        var producedAt = LocalDate.now().minusMonths(2);
        var receipt = new PurchaseReceiveRequest(List.of(new PurchaseReceiveRequest.Line(line.getId(), producedAt)));
        var start = new CountDownLatch(1);
        Callable<Boolean> receive = () -> {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            try {
                purchases.receive(order.getId(), receipt);
                return true;
            } catch (BusinessException busyOrAlreadyReceived) {
                return false;
            }
        };
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(receive);
            var second = workers.submit(receive);
            start.countDown();
            assertEquals(1, (first.get(15, TimeUnit.SECONDS) ? 1 : 0) + (second.get(15, TimeUnit.SECONDS) ? 1 : 0));
        } finally {
            workers.shutdownNow();
        }
        assertEquals(2, purchases.lines(order.getId()).get(0).getInboundQuantity());
        var items = sql.queryForList("""
                SELECT equipment_no FROM equipment_item
                WHERE purchase_order_id = ? AND produced_at = ? AND status = 20
                """, String.class, order.getId(), producedAt);
        assertEquals(2, items.size());
        assertEquals(2, new HashSet<>(items).size());
    }

    @Test
    void repeatedScanAndInspectionKeepOneTodoAndOneRecord() {
        todos.scanAndGenerate();
        var overdue = todos.pageTodos(1, 100, 0, "INSPECTION", null, true);
        TodoView todo = overdue.getRecords().stream()
                .filter(row -> "FE-2026-0001".equals(row.getEquipmentNo()))
                .findFirst().orElseThrow();
        todos.scanAndGenerate();
        assertEquals(1, sql.queryForObject("""
                SELECT COUNT(*) FROM todo WHERE item_id = ? AND todo_type = 'INSPECTION' AND status = 0
                """, Integer.class, todo.getItemId()));

        var request = new InspectionRequest();
        request.setItemId(todo.getItemId());
        request.setTodoId(todo.getId());
        request.setInspectorId(userId("inspect01"));
        request.setResult(1);
        var record = inspections.submit(request);
        assertEquals(todo.getId(), record.getTodoId());
        assertEquals(request.getInspectorId(), todos.getById(todo.getId()).getHandledBy());
        assertThrows(BusinessException.class, () -> inspections.submit(request));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM inspection_record WHERE todo_id = ?",
                Integer.class, todo.getId()));
        var next = sql.queryForObject("SELECT next_inspection_at FROM equipment_item WHERE id = ?",
                LocalDate.class, todo.getItemId());
        assertTrue(next.isAfter(LocalDate.now()));
    }

    private Long userId(String username) {
        return sql.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, username);
    }
}
