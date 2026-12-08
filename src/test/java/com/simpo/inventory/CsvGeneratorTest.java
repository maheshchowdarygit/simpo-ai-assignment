package com.simpo.inventory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvGeneratorTest {

    @TempDir
    Path tempDir;

    @Test
    void generatesExactly500DeterministicMessyRows() throws IOException {
        Path file1 = tempDir.resolve("inv1.csv");
        Path file2 = tempDir.resolve("inv2.csv");

        CsvGenerator.generate(file1);
        CsvGenerator.generate(file2);

        List<String> lines1 = Files.readAllLines(file1);
        List<String> lines2 = Files.readAllLines(file2);

        // 1 header line + 500 data rows
        assertEquals(501, lines1.size());
        assertEquals("sku,name,qty", lines1.get(0));
        assertEquals(lines1, lines2);

        boolean has00124 = false;
        boolean has124 = false;
        boolean hasMissingSku = false;
        boolean hasNegativeQty = false;
        boolean hasUnitQty = false;
        boolean hasWordQty = false;
        boolean hasDuplicateSku = false;
        Set<String> seenSkus = new HashSet<>();

        for (int i = 1; i < lines1.size(); i++) {
            String[] parts = lines1.get(i).split(",", -1);
            assertEquals(3, parts.length);
            String sku = parts[0].trim();
            String qty = parts[2].trim();

            if ("00124".equals(sku)) has00124 = true;
            if ("124".equals(sku)) has124 = true;
            if (sku.isEmpty()) {
                hasMissingSku = true;
            } else if (!seenSkus.add(sku)) {
                hasDuplicateSku = true;
            }

            if (qty.startsWith("-")) hasNegativeQty = true;
            if (qty.contains("pcs")) hasUnitQty = true;
            if ("ten".equals(qty)) hasWordQty = true;
        }

        assertTrue(has00124, "Expected SKU 00124");
        assertTrue(has124, "Expected SKU 124");
        assertTrue(hasMissingSku, "Expected missing SKU rows");
        assertTrue(hasNegativeQty, "Expected negative stock rows");
        assertTrue(hasUnitQty, "Expected quantity with units like '10 pcs'");
        assertTrue(hasWordQty, "Expected word quantity like 'ten'");
        assertTrue(hasDuplicateSku, "Expected duplicate SKU rows");
    }
}
