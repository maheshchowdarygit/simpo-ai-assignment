package com.simpo.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

/**
 * Handles stock reservation and order persistence using an atomic conditional UPDATE.
 */
@Service
public class OrderService {

    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String REASON_INSUFFICIENT_STOCK = "INSUFFICIENT_STOCK";

    private final JdbcTemplate jdbcTemplate;

    public OrderService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public OrderResult placeOrder(String sku, int qty) {
        // Atomic check-and-deduct: only updates when enough stock exists
        int updated = jdbcTemplate.update(
                "UPDATE stock SET qty = qty - ? WHERE sku = ? AND qty >= ?",
                qty, sku, qty
        );

        String status = (updated == 1) ? STATUS_CONFIRMED : STATUS_REJECTED;
        String reason = (updated == 1) ? "" : REASON_INSUFFICIENT_STOCK;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO orders (sku, qty, status, reason) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, sku);
            ps.setInt(2, qty);
            ps.setString(3, status);
            ps.setString(4, reason);
            return ps;
        }, keyHolder);

        long id = keyHolder.getKey().longValue();
        return new OrderResult(id, sku, qty, status, reason);
    }

    public RejectedReport getRejectedReport() {
        List<RejectedOrderItem> rejectedOrders = jdbcTemplate.query(
                "SELECT id, sku, qty, reason FROM orders WHERE status = ? ORDER BY id",
                (rs, rowNum) -> {
                    long id = rs.getLong("id");
                    String sku = rs.getString("sku");
                    int qty = rs.getInt("qty");
                    String reason = rs.getString("reason");
                    String message = "Order #" + id + " rejected: not enough stock on the shelf for SKU '"
                            + sku + "' (buyer requested " + qty + ").";
                    return new RejectedOrderItem(id, sku, qty, reason, message);
                },
                STATUS_REJECTED
        );

        List<RejectedImportItem> rejectedImports = jdbcTemplate.query(
                "SELECT row_no, raw_sku, reason FROM import_log WHERE outcome = ? ORDER BY row_no",
                (rs, rowNum) -> {
                    int rowNo = rs.getInt("row_no");
                    String rawSku = rs.getString("raw_sku");
                    String reason = rs.getString("reason");
                    String message = formatImportMessage(rowNo, rawSku, reason);
                    return new RejectedImportItem(rowNo, rawSku, reason, message);
                },
                InventoryImporter.OUTCOME_REJECTED
        );

        return new RejectedReport(rejectedOrders, rejectedImports);
    }

    private String formatImportMessage(int rowNo, String rawSku, String reason) {
        if ("Missing SKU".equals(reason)) {
            return "Sync Failed (CSV row " + rowNo + "): part SKU is blank — find the part number and fix the sheet.";
        }
        if (reason != null && reason.startsWith("Negative stock:")) {
            return "Sync Failed (CSV row " + rowNo + ", SKU '" + rawSku.trim() + "'): "
                    + reason + " — check the physical shelf count and correct the sheet.";
        }
        return "Sync Failed (CSV row " + rowNo + ", SKU '" + rawSku + "'): " + reason;
    }

    public record OrderResult(long id, String sku, int qty, String status, String reason) {
    }

    public record RejectedOrderItem(long orderId, String sku, int qty, String code, String message) {
    }

    public record RejectedImportItem(int rowNo, String rawSku, String code, String message) {
    }

    public record RejectedReport(
            List<RejectedOrderItem> rejectedOrders,
            List<RejectedImportItem> rejectedImports) {
    }
}
