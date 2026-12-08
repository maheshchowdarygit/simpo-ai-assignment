-- Stock table: SKU is text so leading zeros like "00124" are preserved
CREATE TABLE IF NOT EXISTS stock (
    sku TEXT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    qty INT NOT NULL
);

-- Audit log for every single row processed from the CSV import
CREATE TABLE IF NOT EXISTS import_log (
    row_no INT NOT NULL,
    raw_sku VARCHAR(255),
    outcome VARCHAR(50) NOT NULL,
    reason VARCHAR(255),
    merged_into_sku VARCHAR(255)
);

-- Every incoming order attempt and whether it was confirmed or rejected
CREATE TABLE IF NOT EXISTS orders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    sku VARCHAR(255) NOT NULL,
    qty INT NOT NULL,
    status VARCHAR(50) NOT NULL,
    reason VARCHAR(255)
);
