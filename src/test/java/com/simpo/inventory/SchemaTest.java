package com.simpo.inventory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
class SchemaTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void schemaCreatesAllThreeTables() {
        // Querying COUNT(*) proves each table was created by schema.sql on startup
        assertNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM stock", Integer.class));
        assertNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM import_log", Integer.class));
        assertNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class));
    }
}
