package com.simpo.inventory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ImporterTest {

    @Autowired
    private InventoryImporter importer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    @Test
    void importsAll500RowsAndCountsSumTo500() throws IOException {
        Path csv = tempDir.resolve("inventory.csv");
        CsvGenerator.generate(csv);

        Map<String, Integer> counts = importer.importCsv(csv);

        // Must have exactly 4 outcomes summing to 500
        assertEquals(4, counts.size(), "Expected 4 distinct outcomes: " + counts);
        int sum = counts.values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(500, sum);
        assertEquals(500, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM import_log", Integer.class));

        // Verify "00124" and "124" are stored as two distinct parts with their surviving quantities
        Integer qty00124 = jdbcTemplate.queryForObject(
                "SELECT qty FROM stock WHERE sku = '00124'", Integer.class);
        Integer qty124 = jdbcTemplate.queryForObject(
                "SELECT qty FROM stock WHERE sku = '124'", Integer.class);
        assertEquals(25, qty00124);
        assertEquals(40, qty124);

        // Verify IMPORTED_UNCHANGED rows have an empty reason
        Integer nonEmptyUnchangedReasons = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM import_log WHERE outcome = 'IMPORTED_UNCHANGED' AND reason <> ''",
                Integer.class);
        assertEquals(0, nonEmptyUnchangedReasons);

        // Verify MERGED rows record merged_into_sku and keep surviving row quantity unchanged
        Integer missingMergedTarget = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM import_log WHERE outcome = 'MERGED' AND merged_into_sku IS NULL",
                Integer.class);
        assertEquals(0, missingMergedTarget);

        // HW-0003 first appears on row 3 with qty 49, and is duplicated later (rows 5, 13, ...);
        // verify the surviving qty stays 49
        Integer hw0003Qty = jdbcTemplate.queryForObject(
                "SELECT qty FROM stock WHERE sku = 'HW-0003'", Integer.class);
        assertEquals(49, hw0003Qty);

        assertNotNull(counts.get(InventoryImporter.OUTCOME_REJECTED));
        assertTrue(counts.get(InventoryImporter.OUTCOME_CORRECTED) > 0);
        System.out.println("Import outcome counts: " + counts + " (sum=" + sum + ")");
    }

    @Test
    void cleansThirteenThroughNineteenWordQuantities() throws IOException {
        Path csv = tempDir.resolve("words.csv");
        Files.writeString(csv, "sku,name,qty\nHW-9001,Bolt,thirteen\nHW-9002,Nut,nineteen\n");

        Map<String, Integer> counts = importer.importCsv(csv);

        assertEquals(2, counts.get(InventoryImporter.OUTCOME_CORRECTED));
        assertEquals(13, jdbcTemplate.queryForObject("SELECT qty FROM stock WHERE sku = 'HW-9001'", Integer.class));
        assertEquals(19, jdbcTemplate.queryForObject("SELECT qty FROM stock WHERE sku = 'HW-9002'", Integer.class));
    }
}
