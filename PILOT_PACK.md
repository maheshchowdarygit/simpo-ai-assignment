# Pilot Pack — Legacy Inventory Sync & Order Integration

---

## Page 1: Pilot Overview, Metric & 30-Day Target

### Workflow: Before vs. After

| Stage | Before (Desktop + Excel) | After (Inventory Sync + Order API) |
|---|---|---|
| **Stock updates** | Warehouse & office maintain separate desktop and Excel copies; messy quantities (`"10 pcs"`, `"ten"`, negative numbers, blank SKUs) slip in silently. | Importer runs 5 deterministic rules: rejects bad rows with plain reasons, cleans messy units, merges duplicates safely, and keeps `"00124"` separate from `"124"`. |
| **Order placement** | B2B buyer orders from an outdated list; two buyers can claim the last unit at once. | `POST /orders` atomically checks and deducts stock in one SQL `UPDATE`; only one buyer gets the last unit (`200`), and the second gets `409 INSUFFICIENT_STOCK`. |
| **When stock is wrong** | Warehouse finds an empty shelf during packing; owner calls the buyer to apologize and change the order. | Every failed import row and rejected order appears in `GET /orders/rejected` with a plain-language reason before packing starts. |

### Pilot Metric
- **Primary Metric**: **Stock-out cancellation rate** — the percentage of B2B portal orders confirmed on screen that later have to be cancelled or changed because the shelf is empty.
- **Operational Guardrail**: **100% CSV audit coverage** — every row in each import batch is logged in `import_log` (no silent skips) and flagged in `GET /orders/rejected` if rejected.

### Baseline & 30-Day Target
- **Assumed Baseline** *(clearly labelled as assumed — the legacy desktop + Excel process has no automated cancellation log)*: **12% stock-out cancellation rate** (roughly 12 orders out of every 100 require a manual owner call to change or cancel).
- **30-Day Pilot Target**: **80% reduction** in stock-out cancellations — bringing the rate down from the assumed **12% baseline to ≤ 2.4%** within 30 days of rollout.
- **How we measure during the 30-day pilot**: Compare `orders` where `status = 'CONFIRMED'` (verified against physical picks) and track `status = 'REJECTED'` (`INSUFFICIENT_STOCK`) plus resolved `"Sync Failed"` rows weekly.

---

## Page 2: Warehouse Frontline Guide — Handling `"Sync Failed"`

This guide is for warehouse staff checking daily stock syncs. You do **not** need to read code or SQL.

### What `"Sync Failed"` Means
When our system pulls the daily stock sheet into the B2B portal, it checks every row before letting buyers order from it. If a row says **`Sync Failed`**, that part was **held back from the portal** so buyers don't order something we cannot verify on the shelf.

Open **`GET /orders/rejected`** (or your daily rejection list) to see each held-back row and its plain-English message.

### What to Check (Step by Step)

1. **Message says: `part SKU is blank`**
   - **What happened**: Someone entered a part name and count in the Excel sheet, but left the SKU/Part Number column empty.
   - **What to do**: Look up the SKU sticker on the bin or in the old desktop software, type the exact SKU (keep leading zeros like `00124`!), and save the sheet for the next sync.

2. **Message says: `Negative stock: -4`**
   - **What happened**: The spreadsheet shows a number below zero (usually a typo or an unrecorded return/adjustment).
   - **What to do**: Walk to the shelf, physically count the parts in the bin, and enter the real number (`0` or higher) in the spreadsheet.

3. **Message says: `Order #... rejected: not enough stock on the shelf`**
   - **What happened**: A buyer tried to order more units than the portal had left (for example, two buyers tried to buy the last unit at the same time). The portal already blocked the second order—**do not pack it**.
   - **What to do**: Check the shelf once to confirm the bin is empty (or update the sheet if new stock arrived this morning).

*(Note: If you see `MERGED` or `CORRECTED_AND_IMPORTED` in the audit summary, you don't need to fix anything immediately—the system already cleaned `"10 pcs"`/`"ten"` or kept the first count for duplicate rows.)*

### When to Escalate to the Owner
Escalate to the owner the same day if:
- A **`Sync Failed`** row has a SKU you cannot find anywhere on the shelves or in the old desktop software.
- Physical shelf count differs from the portal count by **more than 5 units** on a high-demand item.
- More than **3 rejected orders** happen on the same SKU in one day (signals a missing purchase order or unlogged shipment).
- An entire CSV batch fails to import or shows `0` updated items.
