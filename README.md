# Legacy Inventory Sync & Order Integration

A minimal, explainable Spring Boot 3 + JDBC + H2 backend that cleans messy legacy inventory CSV exports, logs every row's import outcome, and prevents overselling the last unit on concurrent B2B orders.

## Tech Stack
- Java 21, Spring Boot 3.4.5, Maven
- H2 database in file mode (`./data/inventory`), initialized by [schema.sql](src/main/resources/schema.sql)
- Spring `JdbcTemplate` with plain SQL (no JPA/Hibernate, no Flyway, no Docker)
- JUnit 5 + `@SpringBootTest`

## Setup & Run

### 1. Prerequisites
- Java 21 (`java -version` should show 21; on macOS Homebrew you can set `export JAVA_HOME=/opt/homebrew/opt/openjdk@21`)
- Maven 3.9+

### 2. Run all tests (includes 500-row import count test & last-unit concurrency test)
```bash
mvn test
```

### 3. Start the server
```bash
mvn spring-boot:run
```
The app listens on `http://localhost:8080`.
H2 Web Console is available at `http://localhost:8080/h2-console` using JDBC URL `jdbc:h2:file:./data/inventory`, username `sa`, and an empty password.

### 4. (Optional) Regenerate the 500-row sample CSV
```bash
mvn compile
java -cp target/classes com.simpo.inventory.CsvGenerator sample-inventory.csv
```

## API Usage (`curl` Examples)

### 1. Import the 500-row CSV (`POST /import`)
```bash
curl -s -X POST http://localhost:8080/import
```
Response:
```json
{"CORRECTED_AND_IMPORTED":134,"IMPORTED_UNCHANGED":238,"MERGED":46,"REJECTED":82}
```

### 2. Place an order that succeeds (`POST /orders` -> `200 OK`)
```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{"sku":"00124","qty":2}'
```
Response:
```json
{"id":1,"sku":"00124","qty":2,"status":"CONFIRMED","reason":""}
HTTP 200
```

### 3. Place an order when stock is too low (`POST /orders` -> `409 Conflict`)
```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{"sku":"00124","qty":999}'
```
Response:
```json
{"id":2,"sku":"00124","qty":999,"status":"REJECTED","reason":"INSUFFICIENT_STOCK"}
HTTP 409
```

### 4. List rejected orders & rejected CSV rows for warehouse staff (`GET /orders/rejected`)
```bash
curl -s http://localhost:8080/orders/rejected
```
Sample response:
```json
{
  "rejectedOrders": [
    {
      "orderId": 2,
      "sku": "00124",
      "qty": 999,
      "code": "INSUFFICIENT_STOCK",
      "message": "Order #2 rejected: not enough stock on the shelf for SKU '00124' (buyer requested 999)."
    }
  ],
  "rejectedImports": [
    {
      "rowNo": 6,
      "rawSku": "",
      "code": "Missing SKU",
      "message": "Sync Failed (CSV row 6): part SKU is blank — find the part number and fix the sheet."
    }
  ]
}
```

## Outcome-Count SQL Query & Verified Result

Query in [InventoryImporter.java](src/main/java/com/simpo/inventory/InventoryImporter.java):
```sql
SELECT outcome, COUNT(*) AS row_count
FROM import_log
GROUP BY outcome
ORDER BY outcome;
```

Verified result on `sample-inventory.csv` (asserted in [ImporterTest.java](src/test/java/com/simpo/inventory/ImporterTest.java)):

| outcome | row_count |
|---|---:|
| `CORRECTED_AND_IMPORTED` | 134 |
| `IMPORTED_UNCHANGED` | 238 |
| `MERGED` | 46 |
| `REJECTED` | 82 |
| **Total** | **500** |

## Deliverables
- [PILOT_PACK.md](PILOT_PACK.md) — 2-page Pilot Pack (before/after workflow, metric, assumed baseline, 80% target, and warehouse staff guide)
- [VIDEO_SCRIPT.md](VIDEO_SCRIPT.md) — 3-minute demo script with timestamps and SQL verification queries

---

## Engineering & AI Log

### Tools Used and Each One's Job
- **Antigravity AI Pair Programmer**: scaffolded the Spring Boot project, wrote plain JDBC/SQL queries, regex quantity parsing, JUnit 5 integration tests, and documentation in 6 incremental phases.
- **OpenJDK 21 (`openjdk@21` via Homebrew) & Apache Maven 3.10.2**: compiled the project, packaged the runnable JAR, and ran the JUnit 5 / `@SpringBootTest` test suite.
- **Spring Boot 3.4.5 (`spring-boot-starter-web`, `spring-boot-starter-jdbc`, `spring-boot-starter-test`) + H2 2.3.232**: provided REST endpoints, `JdbcTemplate`, transaction management, and file-mode SQL persistence.
- **`curl`**: verified live HTTP status codes and JSON payloads against the running server on port `8080`.

### AI Contributions
- **Maven & schema boilerplate**: `pom.xml` dependencies and `CREATE TABLE IF NOT EXISTS` definitions in `src/main/resources/schema.sql`.
- **Quantity-cleaning regexes & word map** in `InventoryImporter.java`:
  - `^-?\d+$` (plain integer)
  - `^(-?\d+)\s+[a-zA-Z]+$` (unit suffix extraction such as `"59 pcs"`)
  - `WORD_NUMBERS` lookup map for word quantities `zero` through `twenty` (expanded from the initial list after spotting missing `"thirteen"`–`"nineteen"` entries)
- **Atomic order reservation SQL** in `OrderService.java`:
  ```sql
  UPDATE stock SET qty = qty - ? WHERE sku = ? AND qty >= ?
  ```
- **Concurrency test harness** in `LastUnitConcurrencyTest.java` using `ExecutorService` + `CountDownLatch` (`readyLatch` and `startLatch`) over `TestRestTemplate`.

### Rejected Code (Discarded & Why)
In Phase 1, the AI initially generated this assertion in `SchemaTest.java`:
```java
@Test
void schemaCreatesAllThreeTables() {
    // Querying COUNT(*) proves each table was created by schema.sql on startup
    assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM stock", Integer.class));
    assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM import_log", Integer.class));
    assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders", Integer.class));
}
```
**What it got wrong:** Because H2 is configured in **file mode** (`jdbc:h2:file:./target/test-inventory`), rows written by `ImporterTest` persist on disk after the test finishes. On any subsequent `mvn test` run without `mvn clean`, `stock` and `import_log` already contain 500 rows, causing `assertEquals(0, ...)` to fail. We discarded the `0`-row assumption and replaced it with `assertNotNull(...)` so `SchemaTest` verifies table existence regardless of previous test runs.

### Design Decisions
1. **Atomic conditional `UPDATE` vs `SELECT ... FOR UPDATE` (`POST /orders`)**:
   - **Choice**: Single statement `UPDATE stock SET qty = qty - ? WHERE sku = ? AND qty >= ?`, checking the affected row count (`1` -> `200 CONFIRMED`, `0` -> `409 INSUFFICIENT_STOCK`).
   - **Alternative considered**: Reading the row with `SELECT qty FROM stock WHERE sku = ? FOR UPDATE` and issuing a separate `UPDATE` in application code.
   - **Why**: The single conditional `UPDATE` is simpler, shorter, and delegates row-level locking and condition checking atomically to H2 without a two-step read-then-write round trip.
2. **Duplicate SKU merge rule (`MERGED`)**:
   - **Choice**: Keep the surviving (first valid) row's quantity unchanged in `stock`, ignore the duplicate row's quantity, and record `merged_into_sku` in `import_log`.
   - **Alternative considered**: Adding the duplicate's quantity onto the existing row's `qty`.
   - **Why**: Legacy Excel sheets and old desktop exports frequently export overlapping snapshots of the same bin; summing duplicates would silently inflate stock counts and cause ghost inventory.
3. **String SKUs (`TEXT PRIMARY KEY`)**:
   - **Choice**: Keep `sku` as `TEXT` / `String` across CSV parsing, SQL schema, and API payloads.
   - **Why**: Preserves leading zeros so `"00124"` and `"124"` remain two distinct parts rather than colliding as integer `124`.

### Hardest Bug
- **Failing case**: Running the test suite in file-mode H2 (`./target/test-inventory`) leaked state between runs—once `ImporterTest` imported 500 rows, `SchemaTest` (`assertEquals(0, ...)` on `SELECT COUNT(*)`) was brittle across consecutive test runs, and `OrderControllerTest` needed explicit cleanup of `import_log`, `orders`, and `stock` in `@BeforeEach`.
- **Fix & verification**: Updated `SchemaTest` to verify queryability via `assertNotNull(...)`, added full `@BeforeEach` cleanup in `OrderControllerTest` and `LastUnitConcurrencyTest`, and ran `mvn test` / `mvn package` consecutively without `mvn clean`—all 9 tests passed consistently (`Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`).
