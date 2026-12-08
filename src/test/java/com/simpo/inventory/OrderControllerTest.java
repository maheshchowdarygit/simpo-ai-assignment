package com.simpo.inventory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderControllerTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setupStock() {
        jdbcTemplate.update("DELETE FROM orders");
        jdbcTemplate.update("DELETE FROM import_log");
        jdbcTemplate.update("DELETE FROM stock");
        jdbcTemplate.update("INSERT INTO stock (sku, name, qty) VALUES ('00124', 'Hex Bolt M6', 5)");
    }

    @Test
    void confirmsOrderWhenStockIsSufficient() {
        ResponseEntity<OrderService.OrderResult> response = restTemplate.postForEntity(
                "/orders",
                new OrderController.OrderRequest("00124", 3),
                OrderService.OrderResult.class
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        OrderService.OrderResult body = response.getBody();
        assertNotNull(body);
        assertEquals("00124", body.sku());
        assertEquals(3, body.qty());
        assertEquals(OrderService.STATUS_CONFIRMED, body.status());
        assertEquals("", body.reason());

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT qty FROM stock WHERE sku = '00124'", Integer.class);
        assertEquals(2, remaining);

        Integer savedOrders = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE id = ? AND status = 'CONFIRMED'",
                Integer.class, body.id());
        assertEquals(1, savedOrders);
    }

    @Test
    void rejectsOrderWith409WhenStockIsInsufficient() {
        ResponseEntity<OrderService.OrderResult> response = restTemplate.postForEntity(
                "/orders",
                new OrderController.OrderRequest("00124", 10),
                OrderService.OrderResult.class
        );

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        OrderService.OrderResult body = response.getBody();
        assertNotNull(body);
        assertEquals(OrderService.STATUS_REJECTED, body.status());
        assertEquals(OrderService.REASON_INSUFFICIENT_STOCK, body.reason());

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT qty FROM stock WHERE sku = '00124'", Integer.class);
        assertEquals(5, remaining);

        Integer savedOrders = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE id = ? AND status = 'REJECTED' AND reason = 'INSUFFICIENT_STOCK'",
                Integer.class, body.id());
        assertEquals(1, savedOrders);
    }

    @Test
    void returns400ForInvalidQuantity() {
        ResponseEntity<OrderService.OrderResult> response = restTemplate.postForEntity(
                "/orders",
                new OrderController.OrderRequest("00124", 0),
                OrderService.OrderResult.class
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void listsRejectedOrdersAndRejectedImportsInPlainLanguage() {
        // Trigger one rejected order (asking for 99 when only 5 exist)
        restTemplate.postForEntity(
                "/orders",
                new OrderController.OrderRequest("00124", 99),
                OrderService.OrderResult.class
        );
        // Add one rejected CSV import row
        jdbcTemplate.update(
                "INSERT INTO import_log (row_no, raw_sku, outcome, reason, merged_into_sku) VALUES (?, ?, ?, ?, ?)",
                6, "", InventoryImporter.OUTCOME_REJECTED, "Missing SKU", null
        );

        ResponseEntity<OrderService.RejectedReport> response = restTemplate.getForEntity(
                "/orders/rejected",
                OrderService.RejectedReport.class
        );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        OrderService.RejectedReport report = response.getBody();
        assertNotNull(report);
        assertEquals(1, report.rejectedOrders().size());
        assertEquals(1, report.rejectedImports().size());
        assertTrue(report.rejectedOrders().get(0).message().contains("not enough stock on the shelf"));
        assertTrue(report.rejectedImports().get(0).message().contains("Sync Failed"));
    }
}
