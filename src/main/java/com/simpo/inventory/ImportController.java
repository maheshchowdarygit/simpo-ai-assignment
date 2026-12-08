package com.simpo.inventory;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * Triggers a CSV import into the stock and import_log tables.
 */
@RestController
public class ImportController {

    private final InventoryImporter importer;

    public ImportController(InventoryImporter importer) {
        this.importer = importer;
    }

    @PostMapping("/import")
    public Map<String, Integer> importInventory(
            @RequestParam(defaultValue = "sample-inventory.csv") String file) throws IOException {
        return importer.importCsv(Path.of(file));
    }
}
