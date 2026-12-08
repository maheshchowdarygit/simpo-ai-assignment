package com.simpo.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Imports messy legacy inventory CSV rows into `stock` and logs every row's outcome in `import_log`.
 */
@Service
public class InventoryImporter {

    public static final String OUTCOME_IMPORTED_UNCHANGED = "IMPORTED_UNCHANGED";
    public static final String OUTCOME_CORRECTED = "CORRECTED_AND_IMPORTED";
    public static final String OUTCOME_MERGED = "MERGED";
    public static final String OUTCOME_REJECTED = "REJECTED";

    public static final String OUTCOME_COUNTS_SQL =
            "SELECT outcome, COUNT(*) AS row_count FROM import_log GROUP BY outcome ORDER BY outcome";

    private static final Pattern CLEAN_INT = Pattern.compile("^-?\\d+$");
    private static final Pattern NUMBER_WITH_UNIT = Pattern.compile("^(-?\\d+)\\s+[a-zA-Z]+$");

    private static final Map<String, Integer> WORD_NUMBERS = Map.ofEntries(
            Map.entry("zero", 0),
            Map.entry("one", 1),
            Map.entry("two", 2),
            Map.entry("three", 3),
            Map.entry("four", 4),
            Map.entry("five", 5),
            Map.entry("six", 6),
            Map.entry("seven", 7),
            Map.entry("eight", 8),
            Map.entry("nine", 9),
            Map.entry("ten", 10),
            Map.entry("eleven", 11),
            Map.entry("twelve", 12),
            Map.entry("thirteen", 13),
            Map.entry("fourteen", 14),
            Map.entry("fifteen", 15),
            Map.entry("sixteen", 16),
            Map.entry("seventeen", 17),
            Map.entry("eighteen", 18),
            Map.entry("nineteen", 19),
            Map.entry("twenty", 20)
    );

    private final JdbcTemplate jdbcTemplate;

    public InventoryImporter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public Map<String, Integer> importCsv(Path csvPath) throws IOException {
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);

        // Replace current stock snapshot and audit log so re-running an import stays clean
        jdbcTemplate.update("DELETE FROM import_log");
        jdbcTemplate.update("DELETE FROM stock");

        Set<String> importedSkus = new HashSet<>();

        // Skip header line (index 0); data rows are numbered 1..N
        for (int i = 1; i < lines.size(); i++) {
            int rowNo = i;
            String line = lines.get(i);
            String[] cols = line.split(",", -1);

            String rawSku = cols.length > 0 ? cols[0] : "";
            String name = cols.length > 1 ? cols[1].trim() : "";
            String rawQty = cols.length > 2 ? cols[2] : "";

            String sku = rawSku.trim();

            // Rule 1: missing SKU -> REJECTED
            if (sku.isEmpty()) {
                logRow(rowNo, rawSku, OUTCOME_REJECTED, "Missing SKU", null);
                continue;
            }

            ParsedQty parsedQty = parseQuantity(rawQty);
            if (parsedQty == null) {
                logRow(rowNo, rawSku, OUTCOME_REJECTED, "Unreadable quantity: " + rawQty.trim(), null);
                continue;
            }

            // Rule 2: negative stock -> REJECTED
            if (parsedQty.value() < 0) {
                logRow(rowNo, rawSku, OUTCOME_REJECTED, "Negative stock: " + rawQty.trim(), null);
                continue;
            }

            // Rule 3: SKU already imported -> MERGED (keep surviving row's qty unchanged)
            if (importedSkus.contains(sku)) {
                logRow(rowNo, rawSku, OUTCOME_MERGED,
                        "Duplicate SKU; kept surviving stock quantity and ignored duplicate", sku);
                continue;
            }

            // Valid new SKU: insert into stock
            jdbcTemplate.update(
                    "INSERT INTO stock (sku, name, qty) VALUES (?, ?, ?)",
                    sku, name, parsedQty.value()
            );
            importedSkus.add(sku);

            // Rule 4: quantity needed cleaning -> CORRECTED_AND_IMPORTED
            if (parsedQty.neededCleaning()) {
                logRow(rowNo, rawSku, OUTCOME_CORRECTED,
                        "Cleaned quantity '" + rawQty.trim() + "' to " + parsedQty.value(), null);
            } else {
                // Rule 5: otherwise -> IMPORTED_UNCHANGED (reason must be empty)
                logRow(rowNo, rawSku, OUTCOME_IMPORTED_UNCHANGED, "", null);
            }
        }

        return getOutcomeCounts();
    }

    public Map<String, Integer> getOutcomeCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        jdbcTemplate.query(OUTCOME_COUNTS_SQL, rs -> {
            counts.put(rs.getString("outcome"), rs.getInt("row_count"));
        });
        return counts;
    }

    private void logRow(int rowNo, String rawSku, String outcome, String reason, String mergedIntoSku) {
        jdbcTemplate.update(
                "INSERT INTO import_log (row_no, raw_sku, outcome, reason, merged_into_sku) VALUES (?, ?, ?, ?, ?)",
                rowNo, rawSku, outcome, reason, mergedIntoSku
        );
    }

    private ParsedQty parseQuantity(String rawQty) {
        if (rawQty == null) {
            return null;
        }
        String trimmed = rawQty.trim();

        // Plain integer with no extra spaces or units
        if (CLEAN_INT.matcher(trimmed).matches()) {
            boolean hadOuterSpaces = !trimmed.equals(rawQty);
            return new ParsedQty(Integer.parseInt(trimmed), hadOuterSpaces);
        }

        // Number followed by a unit like "10 pcs"
        Matcher unitMatcher = NUMBER_WITH_UNIT.matcher(trimmed);
        if (unitMatcher.matches()) {
            int value = Integer.parseInt(unitMatcher.group(1));
            return new ParsedQty(value, true);
        }

        // Word number like "ten"
        Integer wordValue = WORD_NUMBERS.get(trimmed.toLowerCase());
        if (wordValue != null) {
            return new ParsedQty(wordValue, true);
        }

        return null;
    }

    private record ParsedQty(int value, boolean neededCleaning) {
    }
}
