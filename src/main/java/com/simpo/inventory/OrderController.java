package com.simpo.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint for placing B2B orders against current stock.
 */
@RestController
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping("/orders")
    public ResponseEntity<OrderService.OrderResult> createOrder(@RequestBody OrderRequest request) {
        if (request == null || request.sku() == null || request.sku().isBlank() || request.qty() <= 0) {
            return ResponseEntity.badRequest().build();
        }

        OrderService.OrderResult result = orderService.placeOrder(request.sku().trim(), request.qty());
        if (OrderService.STATUS_CONFIRMED.equals(result.status())) {
            return ResponseEntity.ok(result);
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(result);
    }

    @GetMapping("/orders/rejected")
    public OrderService.RejectedReport getRejected() {
        return orderService.getRejectedReport();
    }

    public record OrderRequest(String sku, int qty) {
    }
}
