package com.simpo.inventory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LastUnitConcurrencyTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setupLastUnit() {
        jdbcTemplate.update("DELETE FROM orders");
        jdbcTemplate.update("DELETE FROM stock");
        jdbcTemplate.update("INSERT INTO stock (sku, name, qty) VALUES ('00124', 'Hex Bolt M6', 1)");
    }

    @Test
    void twoBuyersForLastUnitExactlyOneSucceedsAndStockNeverGoesNegative() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        Callable<ResponseEntity<OrderService.OrderResult>> buyerTask = () -> {
            readyLatch.countDown();
            startLatch.await(); // Both buyers fire at the exact same instant
            return restTemplate.postForEntity(
                    "/orders",
                    new OrderController.OrderRequest("00124", 1),
                    OrderService.OrderResult.class
            );
        };

        try {
            Future<ResponseEntity<OrderService.OrderResult>> buyer1Future = pool.submit(buyerTask);
            Future<ResponseEntity<OrderService.OrderResult>> buyer2Future = pool.submit(buyerTask);

            readyLatch.await();
            startLatch.countDown();

            ResponseEntity<OrderService.OrderResult> r1 = buyer1Future.get();
            ResponseEntity<OrderService.OrderResult> r2 = buyer2Future.get();

            List<ResponseEntity<OrderService.OrderResult>> responses = List.of(r1, r2);
            long confirmedCount = responses.stream()
                    .filter(r -> r.getStatusCode() == HttpStatus.OK)
                    .count();
            long rejectedCount = responses.stream()
                    .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT)
                    .count();

            Integer finalQty = jdbcTemplate.queryForObject(
                    "SELECT qty FROM stock WHERE sku = '00124'", Integer.class);
            List<Map<String, Object>> orderRows = jdbcTemplate.queryForList(
                    "SELECT id, sku, qty, status, reason FROM orders ORDER BY id");

            // Print clean summary for the demo video
            System.out.println("=== LAST-UNIT CONCURRENCY TEST RESULTS ===");
            System.out.println("Initial stock for SKU 00124: 1");
            System.out.println("Buyer 1 -> HTTP " + r1.getStatusCode().value() + " : " + r1.getBody());
            System.out.println("Buyer 2 -> HTTP " + r2.getStatusCode().value() + " : " + r2.getBody());
            System.out.println("Final stock for SKU 00124: " + finalQty);
            System.out.println("Saved orders rows: " + orderRows);
            System.out.println("==========================================");

            assertEquals(1, confirmedCount, "Exactly one buyer should get the last unit");
            assertEquals(1, rejectedCount, "Exactly one buyer should get 409 Conflict");
            assertEquals(0, finalQty, "Stock must be 0 and never negative");
            assertEquals(2, orderRows.size());
        } finally {
            pool.shutdownNow();
        }
    }
}
