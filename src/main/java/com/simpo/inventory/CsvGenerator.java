package com.simpo.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates a deterministic 500-row messy inventory CSV file for testing and demos.
 * Plain Java class with a fixed random seed so every run produces the exact same rows.
 */
public class CsvGenerator {

    public static final int ROW_COUNT = 500;
    private static final long SEED = 42L;

    private static final String[] PART_NAMES = {
            "Hex Bolt M6", "Flat Washer M8", "PVC Elbow 1in", "Brass Valve 1/2in",
            "Steel Bracket 4in", "Copper Pipe 2m", "Wood Screw 35mm", "Rubber Gasket",
            "Ball Bearing 6204", "Toggle Clamp", "Nylon Anchor 8mm", "Gate Latch"
    };

    private static final String[] WORD_QUANTITIES = {
            "one", "two", "five", "ten", "twelve", "fifteen", "twenty"
    };

    private static final String[] UNIT_SUFFIXES = {
            "pcs", "units", "boxes", "nos"
    };

    public static void main(String[] args) throws IOException {
        Path output = args.length > 0 ? Path.of(args[0]) : Path.of("sample-inventory.csv");
        generate(output);
        System.out.println("Generated " + ROW_COUNT + " rows in " + output.toAbsolutePath());
    }

    public static void generate(Path outputPath) throws IOException {
        Random random = new Random(SEED);
        List<String> lines = new ArrayList<>(ROW_COUNT + 1);
        lines.add("sku,name,qty");

        // Keep track of valid SKUs we've emitted so we can inject realistic duplicates
        List<String> seenSkus = new ArrayList<>();

        // Rows 1 & 2: intentionally include "00124" and "124" as two distinct parts
        lines.add("00124,Hex Bolt M6 (Zero-Padded),25");
        seenSkus.add("00124");

        lines.add("124,Flat Washer M8 (Unpadded),40");
        seenSkus.add("124");

        for (int row = 3; row <= ROW_COUNT; row++) {
            String name = PART_NAMES[random.nextInt(PART_NAMES.length)];
            int roll = random.nextInt(100);

            String sku;
            String qty;

            if (roll < 8) {
                // ~8% missing SKU (blank or spaces)
                sku = (row % 2 == 0) ? "" : "   ";
                qty = String.valueOf(1 + random.nextInt(50));
            } else if (roll < 16) {
                // ~8% negative stock
                sku = formatSku(row);
                qty = String.valueOf(-(1 + random.nextInt(20)));
            } else if (roll < 26 && !seenSkus.isEmpty()) {
                // ~10% duplicate SKU from earlier in the file
                sku = seenSkus.get(random.nextInt(seenSkus.size()));
                qty = String.valueOf(1 + random.nextInt(100));
            } else if (roll < 42) {
                // ~16% messy unit string like "10 pcs"
                sku = formatSku(row);
                seenSkus.add(sku);
                int amount = 1 + random.nextInt(60);
                String unit = UNIT_SUFFIXES[random.nextInt(UNIT_SUFFIXES.length)];
                qty = amount + " " + unit;
            } else if (roll < 52) {
                // ~10% number written as a word like "ten"
                sku = formatSku(row);
                seenSkus.add(sku);
                qty = WORD_QUANTITIES[random.nextInt(WORD_QUANTITIES.length)];
            } else {
                // ~48% clean numeric row
                sku = formatSku(row);
                seenSkus.add(sku);
                qty = String.valueOf(1 + random.nextInt(120));
            }

            lines.add(sku + "," + name + "," + qty);
        }

        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }
        Files.write(outputPath, lines, StandardCharsets.UTF_8);
    }

    private static String formatSku(int row) {
        return String.format("HW-%04d", row);
    }
}
