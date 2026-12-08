# Legacy Inventory Sync & Order Integration

A minimal, explainable Spring Boot 3 + JDBC + H2 backend that cleans messy legacy inventory CSV exports, logs every row's import outcome, and prevents overselling the last unit on concurrent B2B orders.

## Tech Stack

- Java 21, Spring Boot 3.4.5, Maven
- H2 database in file mode (`./data/inventory`), initialized by `src/main/resources/schema.sql`
- Spring `JdbcTemplate` with plain SQL (no JPA/Hibernate, no Flyway, no Docker)
- JUnit 5 + `@SpringBootTest`

## Setup & Run

### 1. Prerequisites

- Java 21 (`java -version` should show 21; on macOS Homebrew you can set `export JAVA_HOME=/opt/homebrew/opt/openjdk@21`)
- Maven 3.9+

### 2. Run all tests

```bash
mvn test
```

The test suite includes the 500-row import reconciliation and last-unit concurrency scenario.

### 3. Start the server

```bash
mvn spring-boot:run
```

The app listens on `http://localhost:8080`. The H2 Web Console is available at `http://localhost:8080/h2-console` using JDBC URL `jdbc:h2:file:./data/inventory`, username `sa`, and an empty password.

### 4. (Optional) Regenerate the 500-row sample CSV

```bash
mvn compile
java -cp target/classes com.simpo.inventory.CsvGenerator sample-inventory.csv
```

## API Usage

### 1. Import the 500-row CSV (`POST /import`)

```bash
curl -s -X POST http://localhost:8080/import
```

Example response:

```json
{
  "CORRECTED_AND_IMPORTED": 134,
  "IMPORTED_UNCHANGED": 238,
  "MERGED": 46,
  "REJECTED": 82
}
```

### 2. Place an order that succeeds (`POST /orders` → `200 OK`)

```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{"sku":"00124","qty":2}'
```

Example response:

```json
{"id":1,"sku":"00124","qty":2,"status":"CONFIRMED","reason":""}
HTTP 200
```

### 3. Place an order when stock is too low (`POST /orders` → `409 Conflict`)

```bash
curl -s -w "\nHTTP %{http_code}\n" -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{"sku":"00124","qty":999}'
```

Example response:

```json
{"id":2,"sku":"00124","qty":999,"status":"REJECTED","reason":"INSUFFICIENT_STOCK"}
HTTP 409
```

### 4. List rejected orders and rejected CSV rows (`GET /orders/rejected`)

```bash
curl -s http://localhost:8080/orders/rejected
```

The response includes rejected orders and rejected import rows, with a reason and a staff-facing message for each item.

## Import Outcome Reconciliation

The import log can be checked with:

```sql
SELECT outcome, COUNT(*) AS row_count
FROM import_log
GROUP BY outcome
ORDER BY outcome;
```

Verified result for the included `sample-inventory.csv` (also asserted in `ImporterTest.java`):

| Outcome | Rows |
|---|---:|
| `CORRECTED_AND_IMPORTED` | 134 |
| `IMPORTED_UNCHANGED` | 238 |
| `MERGED` | 46 |
| `REJECTED` | 82 |
| **Total** | **500** |

Each input row receives one final outcome, so the outcome counts reconcile to the 500 input rows.

## Deliverables

- `PILOT_PACK.md` — Pilot Pack with before/after workflow, pilot metric, assumed baseline, target, and warehouse staff guide.
- `VIDEO_SCRIPT.md` — Three-minute demo script with timestamps and SQL verification queries.

---

## Engineering & AI Log

This section records where AI assisted, which implementation decisions I made, what I rejected, and how I tested the resulting behaviour.

### 1. Tools Used

- **Antigravity AI:** Used as a pair-programming assistant for project scaffolding, draft SQL/JDBC queries, quantity-parsing logic, test boilerplate, and documentation. I reviewed and tested generated suggestions before keeping them.
- **Java 21 and Maven:** Used to compile, package, and run the application and its test suite.
- **Spring Boot 3.4.5:** Used to expose the inventory import and order REST endpoints.
- **Spring JDBC (`JdbcTemplate`):** Used for explicit SQL queries and database operations.
- **H2 2.3.232:** Used as the relational database, including file-mode persistence.
- **JUnit 5 and Spring Boot Test:** Used for importer, controller, and concurrency integration tests.
- **curl:** Used to exercise the running REST endpoints and inspect HTTP status codes and JSON responses.

### 2. AI Contributions

I used AI to accelerate repetitive implementation work and to compare possible approaches. Its contributions included:

- Drafting the Maven dependency configuration and initial SQL table definitions.
- Suggesting quantity-parsing patterns for plain integers and values with unit suffixes.
- Drafting the word-to-number lookup map used for supported word quantities.
- Producing an initial version of the conditional stock-update query.
- Generating test scaffolding, including the concurrent-request test structure using `ExecutorService` and `CountDownLatch`.
- Helping draft setup instructions and API examples.

I did not treat generated code as automatically correct. I checked it against the assignment requirements, inspected the SQL behaviour, and used tests and manual API requests to verify the important paths.

### 3. Rejected AI-Generated Code

An early generated version of `SchemaTest.java` assumed that the database tables would be empty whenever the test ran:

```java
@Test
void schemaCreatesAllThreeTables() {
    assertEquals(0, jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM stock", Integer.class));
    assertEquals(0, jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM import_log", Integer.class));
    assertEquals(0, jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM orders", Integer.class));
}
```

**Why I rejected it**

The tests use a file-backed H2 database (`jdbc:h2:file:./target/test-inventory`). Unlike an in-memory database, file-backed H2 retains records between application/test runs. After an importer test inserts data, a later run can find existing rows. Therefore, a zero-row assertion does not prove that the schema was created correctly; it makes the test depend on leftover database contents.

**What I changed**

- Changed the schema test to verify that the tables can be queried, rather than assuming they contain zero rows.
- Added explicit cleanup in tests that require a known starting state.
- Re-ran the tests without relying on manually deleting the H2 database.

This separated two different concerns: checking that the schema exists and preparing predictable test data.

### 4. Key Engineering Decisions

#### A. Conditional SQL update for last-unit protection

**Problem:** Two buyers may request the same final unit at nearly the same time. A separate application-level stock read followed by an update can allow both requests to observe the same available quantity before either deduction is written.

**Decision:** The order service uses a conditional SQL update:

```sql
UPDATE stock
SET qty = qty - ?
WHERE sku = ? AND qty >= ?
```

The application checks the number of affected rows:

- One row updated: the stock deduction succeeded and the order is confirmed.
- Zero rows updated: the requested stock was unavailable and the order is rejected with `INSUFFICIENT_STOCK`.

This puts the availability condition and deduction in one database statement, avoiding the vulnerable application-level read-then-write sequence.

**Verification:** `LastUnitConcurrencyTest` coordinates two competing requests using `ExecutorService` and `CountDownLatch`, then checks the responses and resulting database state. The expected last-unit outcome is one successful order and one insufficient-stock rejection, with stock not falling below zero.

#### B. Duplicate SKU reconciliation

**Problem:** A legacy export can contain the same SKU more than once. Blindly adding duplicate quantities can inflate the recorded stock if the duplicate rows represent overlapping snapshots rather than separate quantities.

**Decision:** The importer tracks successfully imported SKUs using a `HashSet`. The first valid occurrence becomes the surviving inventory row. A later valid occurrence is classified as `MERGED`, linked to the surviving SKU in the import log, and does not add its quantity to the stock total.

**Trade-off:** This is a deliberate rule for this assignment's snapshot-style input. It avoids double-counting, but it assumes duplicate rows are overlapping representations of the same SKU rather than independent stock locations.

#### C. Preserve SKU values as strings

SKUs are treated as text throughout CSV processing, SQL storage, and API requests. Converting them to integers would remove leading zeros: for example, `00124` would become `124`. Keeping the value as a string preserves the identifier exactly and prevents those two representations from being silently collapsed.

#### D. Explicit database operations with JDBC

I chose `JdbcTemplate` and explicit SQL rather than introducing an ORM. The assignment centres on import reconciliation, row outcomes, and a conditional stock update. Keeping the SQL visible makes those operations easier to inspect, explain, and verify directly against the database.

### 5. Hardest Bug: Persistent H2 State Made Tests Depend on Previous Runs

**Observed failure:** A test that expected empty tables could pass on a clean run and fail on a later run. The importer had already written rows to the file-backed H2 database, so the next test execution did not start with an empty database.

**Root cause:** The test was using the database's current row count as proof that schema initialization worked. Those are separate concerns. File-mode H2 persists data, so test results depended on what had run previously.

**Fix:**

1. Changed the schema test to verify that the required tables were queryable instead of asserting that their row counts were zero.
2. Added explicit cleanup to tests that need a known initial database state.
3. Seeded the relevant order/concurrency test data explicitly so the test scenario did not depend on earlier test execution.

**Verification:** I ran the test suite repeatedly, including consecutive runs without manually deleting the H2 test database. The recorded test result was:

```text
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
```

The important lesson was that persistent test databases need deliberate fixture management. A test should establish the state it needs instead of assuming that another test or a previous run left the database in a particular condition.

### 6. Most Important Testing Insight

The most important scenario was not simply checking that one order could reduce stock. It was checking whether the system remained correct when two requests competed for the same final unit.

I verified the workflow at three levels:

- **HTTP/API:** Check the success and conflict responses.
- **Database state:** Check the final inventory quantity.
- **Order records:** Check that both attempts have recorded outcomes.

That end-to-end check is more meaningful than testing the SQL statement in isolation because it exercises the request, service, and persistence path together.

---

## Scope and Limitations

- The included CSV parsing uses simple comma-separated line splitting; it is intended for the generated assignment dataset, not every possible CSV dialect (for example, quoted fields containing commas).
- Duplicate SKU handling follows the snapshot rule described above. It does not attempt to infer whether duplicate rows represent separate physical bins.
- H2 is used for this assignment demonstration. A production deployment would need database selection, operational configuration, access control, monitoring, and migration practices appropriate to its environment.
