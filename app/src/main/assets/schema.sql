-- =====================================================================
-- MunshiAI - SQLite schema (single user, single shop)
-- Offline POS / inventory / khata
--
-- Conventions
--   * Money     : REAL in the MAIN currency unit (Rs 12.50 -> 12.5). Round to 2 dp in code.
--   * Currency  : ONE global currency -> AppSetting('currencyCode').
--   * Quantity  : REAL (0.5 kg, 1.25 litre). Round to 3 dp in code.
--   * Timestamps: TEXT 'YYYY-MM-DD HH:MM:SS' in UTC (full date+time to the second).
--                 Convert with date(ts,'localtime') / datetime(ts,'localtime') for display.
--   * Booleans  : INTEGER 0/1.
--   * 'Transaction' is a reserved SQL word -> table is StoreTransaction.
--   * Foreign keys must be enabled on EVERY connection (done in DatabaseHelper.onConfigure
--     via setForeignKeyConstraintsEnabled(true)). Do NOT run PRAGMA foreign_keys from this
--     script: it is a no-op inside the onCreate transaction.
--   * Derived values are NOT stored (subtotal, paymentStatus, line totals, product name on
--     line items); see views. Customer payments are allocated through LedgerPaymentAllocation.
--   * Triggers and views are stateless, so each one is DROPped and re-CREATEd. That makes this
--     script safe to re-run from onUpgrade; tables/indexes use IF NOT EXISTS and keep data.
--   * All float comparisons inside triggers/CHECKs use ROUND() so binary floating-point residue
--     (e.g. 0.3 - 0.1 - 0.2 = -2.7e-17) can never raise a false constraint error.
-- =====================================================================

-- ---------------------------------------------------------------------
-- AppSetting : key/value settings for the app and the shop
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS AppSetting (
    key        TEXT PRIMARY KEY,
    value      TEXT NOT NULL,
    updatedAt  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT OR IGNORE INTO AppSetting (key, value) VALUES
    ('currencyCode',   'PKR'),
    ('currencySymbol', 'Rs'),
    ('shopName',       '');

-- ---------------------------------------------------------------------
-- Category
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS Category (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    name       TEXT NOT NULL UNIQUE COLLATE NOCASE,
    createdAt  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------------
-- Product
-- stockQuantity is maintained by trigger from InventoryMovement
-- (never UPDATE it directly; insert a movement instead).
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS Product (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    name               TEXT NOT NULL COLLATE NOCASE,
    nameUrdu           TEXT,
    categoryId         INTEGER REFERENCES Category(id) ON DELETE SET NULL,
    unit               TEXT NOT NULL DEFAULT 'pcs',
    sellingPrice       REAL NOT NULL CHECK (sellingPrice >= 0),
    costPrice          REAL NOT NULL DEFAULT 0 CHECK (costPrice >= 0),
    stockQuantity      REAL NOT NULL DEFAULT 0 CHECK (stockQuantity >= 0),
    lowStockThreshold  REAL NOT NULL DEFAULT 0 CHECK (lowStockThreshold >= 0),
    isActive           INTEGER NOT NULL DEFAULT 1 CHECK (isActive IN (0,1)),
    createdAt          TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updatedAt          TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_product_name_unit ON Product(name, unit) WHERE isActive = 1;
CREATE INDEX IF NOT EXISTS idx_product_category ON Product(categoryId);

CREATE TABLE IF NOT EXISTS ProductAlias (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    productId  INTEGER NOT NULL REFERENCES Product(id) ON DELETE CASCADE,
    alias      TEXT NOT NULL COLLATE NOCASE UNIQUE
);
CREATE INDEX IF NOT EXISTS idx_productalias_product ON ProductAlias(productId);

-- ---------------------------------------------------------------------
-- Customer / CustomerAlias
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS Customer (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    name         TEXT NOT NULL COLLATE NOCASE,
    nameUrdu     TEXT,
    phone        TEXT,
    address      TEXT,
    creditLimit  REAL CHECK (creditLimit IS NULL OR creditLimit >= 0),
    isActive     INTEGER NOT NULL DEFAULT 1 CHECK (isActive IN (0,1)),
    createdAt    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updatedAt    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_customer_name ON Customer(name);

CREATE TABLE IF NOT EXISTS CustomerAlias (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    customerId  INTEGER NOT NULL REFERENCES Customer(id) ON DELETE CASCADE,
    alias       TEXT NOT NULL COLLATE NOCASE,
    UNIQUE (customerId, alias)
);
CREATE INDEX IF NOT EXISTS idx_customeralias_alias ON CustomerAlias(alias);

-- ---------------------------------------------------------------------
-- StoreTransaction (header)
--   type: SALE | PURCHASE | RETURN
--   customerId is ON DELETE RESTRICT: deleting a customer used to set it to NULL, which
--   violated the "no anonymous debt" CHECK and crashed. Customers are soft-deleted (isActive=0).
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS StoreTransaction (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    receiptNo    TEXT UNIQUE,
    type         TEXT NOT NULL CHECK (type IN ('SALE','PURCHASE','RETURN')),
    customerId   INTEGER REFERENCES Customer(id) ON DELETE RESTRICT,
    discount     REAL NOT NULL DEFAULT 0 CHECK (discount >= 0),
    totalAmount  REAL NOT NULL CHECK (totalAmount >= 0),
    amountPaid   REAL NOT NULL DEFAULT 0 CHECK (amountPaid >= 0),
    source       TEXT NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','AI_TEXT','AI_VOICE')),
    notes        TEXT,
    timestamp    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (type <> 'SALE' OR customerId IS NOT NULL OR ROUND(amountPaid, 2) >= ROUND(totalAmount, 2))
);
CREATE INDEX IF NOT EXISTS idx_txn_timestamp ON StoreTransaction(timestamp);
CREATE INDEX IF NOT EXISTS idx_txn_customer  ON StoreTransaction(customerId);

-- ---------------------------------------------------------------------
-- TransactionItem (unitPrice/unitCost are SNAPSHOTS at time of sale)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS TransactionItem (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    transactionId  INTEGER NOT NULL REFERENCES StoreTransaction(id) ON DELETE CASCADE,
    productId      INTEGER NOT NULL REFERENCES Product(id),
    quantity       REAL NOT NULL CHECK (quantity > 0),
    unitPrice      REAL NOT NULL CHECK (unitPrice >= 0),
    unitCost       REAL NOT NULL DEFAULT 0 CHECK (unitCost >= 0)
);
CREATE INDEX IF NOT EXISTS idx_item_txn     ON TransactionItem(transactionId);
CREATE INDEX IF NOT EXISTS idx_item_product ON TransactionItem(productId);

-- ---------------------------------------------------------------------
-- InventoryMovement (append-only audit trail). quantity is SIGNED.
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS InventoryMovement (
    id                      INTEGER PRIMARY KEY AUTOINCREMENT,
    productId               INTEGER NOT NULL REFERENCES Product(id),
    movementType            TEXT NOT NULL CHECK (movementType IN
        ('OPENING','PURCHASE','SALE','RETURN_IN','RETURN_OUT','ADJUSTMENT','WASTAGE')),
    quantity                REAL NOT NULL CHECK (quantity <> 0),
    referenceTransactionId  INTEGER REFERENCES StoreTransaction(id) ON DELETE SET NULL,
    note                    TEXT,
    timestamp               TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_move_product ON InventoryMovement(productId, timestamp);
CREATE INDEX IF NOT EXISTS idx_move_txn     ON InventoryMovement(referenceTransactionId);

-- ---------------------------------------------------------------------
-- LedgerEntry (customer khata; balance = SUM(amount))
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS LedgerEntry (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    customerId     INTEGER NOT NULL REFERENCES Customer(id),
    entryType      TEXT NOT NULL CHECK (entryType IN ('CREDIT','PAYMENT','ADJUSTMENT')),
    amount         REAL NOT NULL CHECK (amount <> 0),
    transactionId  INTEGER REFERENCES StoreTransaction(id) ON DELETE SET NULL,
    paymentMethod  TEXT CHECK (paymentMethod IS NULL OR
                       paymentMethod IN ('CASH','EASYPAISA','JAZZCASH','BANK','OTHER')),
    idempotencyKey TEXT UNIQUE,
    note           TEXT,
    source         TEXT NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','AI_TEXT','AI_VOICE')),
    timestamp      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((entryType = 'CREDIT'  AND amount > 0) OR
           (entryType = 'PAYMENT' AND amount < 0) OR
           (entryType = 'ADJUSTMENT'))
);
CREATE INDEX IF NOT EXISTS idx_ledger_customer ON LedgerEntry(customerId, timestamp);
CREATE UNIQUE INDEX IF NOT EXISTS idx_one_credit_per_sale
    ON LedgerEntry(transactionId)
    WHERE entryType = 'CREDIT' AND transactionId IS NOT NULL;

CREATE TABLE IF NOT EXISTS LedgerPaymentAllocation (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    paymentEntryId INTEGER NOT NULL REFERENCES LedgerEntry(id),
    transactionId  INTEGER NOT NULL REFERENCES StoreTransaction(id),
    amount         REAL NOT NULL CHECK (amount > 0),
    timestamp      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (paymentEntryId, transactionId)
);
CREATE INDEX IF NOT EXISTS idx_payment_allocation_txn ON LedgerPaymentAllocation(transactionId);
CREATE INDEX IF NOT EXISTS idx_payment_allocation_payment ON LedgerPaymentAllocation(paymentEntryId);

-- ---------------------------------------------------------------------
-- AiCommandLog (evaluation + debugging)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS AiCommandLog (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    rawCommand          TEXT NOT NULL,
    inputMode           TEXT NOT NULL DEFAULT 'TEXT' CHECK (inputMode IN ('TEXT','VOICE')),
    modelName           TEXT,
    modelOutputJson     TEXT,
    parsedIntent        TEXT,
    status              TEXT NOT NULL CHECK (status IN
        ('SUCCESS','PARSE_ERROR','VALIDATION_FAILED','CANCELLED_BY_USER')),
    errorMessage        TEXT,
    inferenceLatencyMs  INTEGER,
    totalLatencyMs      INTEGER,
    userCorrected       INTEGER NOT NULL DEFAULT 0 CHECK (userCorrected IN (0,1)),
    transactionId       INTEGER REFERENCES StoreTransaction(id) ON DELETE SET NULL,
    createdAt           TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ailog_intent ON AiCommandLog(parsedIntent, status);

-- ---------------------------------------------------------------------
-- Financial statement records (module-owned; kept in this asset so upgrades
-- and new installations share the same table definitions).
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ShopExpense (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    expenseDate   TEXT NOT NULL,
    category      TEXT NOT NULL,
    description   TEXT NOT NULL,
    amount        REAL NOT NULL CHECK (amount > 0),
    paymentMethod TEXT NOT NULL CHECK (paymentMethod IN ('CASH','BANK','OTHER'))
);
CREATE INDEX IF NOT EXISTS idx_shopexpense_date ON ShopExpense(expenseDate);

CREATE TABLE IF NOT EXISTS ShopAsset (
    id               INTEGER PRIMARY KEY AUTOINCREMENT,
    name             TEXT NOT NULL,
    purchaseDate     TEXT NOT NULL,
    cost             REAL NOT NULL CHECK (cost > 0),
    residualValue    REAL NOT NULL DEFAULT 0 CHECK (residualValue >= 0 AND residualValue <= cost),
    usefulLifeMonths INTEGER NOT NULL CHECK (usefulLifeMonths > 0),
    paymentMethod    TEXT NOT NULL CHECK (paymentMethod IN ('CASH','BANK','OTHER'))
);
CREATE INDEX IF NOT EXISTS idx_shopasset_purchase_date ON ShopAsset(purchaseDate);

-- =====================================================================
-- TRIGGERS (dropped + recreated so upgrades pick up fixes)
-- =====================================================================

DROP TRIGGER IF EXISTS trg_movement_prevent_negative_stock;
CREATE TRIGGER trg_movement_prevent_negative_stock
BEFORE INSERT ON InventoryMovement
FOR EACH ROW
WHEN ROUND((SELECT stockQuantity FROM Product WHERE id = NEW.productId) + NEW.quantity, 6) < 0
BEGIN
    SELECT RAISE(ABORT, 'Insufficient stock');
END;

DROP TRIGGER IF EXISTS trg_movement_apply_stock;
CREATE TRIGGER trg_movement_apply_stock
AFTER INSERT ON InventoryMovement
FOR EACH ROW
BEGIN
    UPDATE Product SET stockQuantity = ROUND(stockQuantity + NEW.quantity, 6)
    WHERE id = NEW.productId;
END;

DROP TRIGGER IF EXISTS trg_movement_no_update;
CREATE TRIGGER trg_movement_no_update
BEFORE UPDATE ON InventoryMovement
BEGIN
    SELECT RAISE(ABORT, 'InventoryMovement is append-only; insert a correction movement');
END;

DROP TRIGGER IF EXISTS trg_movement_no_delete;
CREATE TRIGGER trg_movement_no_delete
BEFORE DELETE ON InventoryMovement
BEGIN
    SELECT RAISE(ABORT, 'InventoryMovement is append-only; insert a correction movement');
END;

DROP TRIGGER IF EXISTS trg_item_inventory_insert;
CREATE TRIGGER trg_item_inventory_insert
AFTER INSERT ON TransactionItem
FOR EACH ROW
BEGIN
    INSERT INTO InventoryMovement
        (productId, movementType, quantity, referenceTransactionId, note)
    SELECT NEW.productId,
           CASE t.type WHEN 'SALE' THEN 'SALE' ELSE 'RETURN_IN' END,
           CASE t.type WHEN 'SALE' THEN -NEW.quantity ELSE NEW.quantity END,
           t.id,
           CASE t.type WHEN 'SALE' THEN 'Automatic stock-out from sale item'
                       ELSE 'Automatic stock-in from return item' END
    FROM StoreTransaction t
    WHERE t.id = NEW.transactionId AND t.type IN ('SALE','RETURN');
END;

DROP TRIGGER IF EXISTS trg_item_inventory_update;
CREATE TRIGGER trg_item_inventory_update
AFTER UPDATE OF transactionId, productId, quantity ON TransactionItem
FOR EACH ROW
BEGIN
    INSERT INTO InventoryMovement
        (productId, movementType, quantity, referenceTransactionId, note)
    SELECT OLD.productId,
           CASE t.type WHEN 'SALE' THEN 'ADJUSTMENT' ELSE 'RETURN_OUT' END,
           CASE t.type WHEN 'SALE' THEN OLD.quantity ELSE -OLD.quantity END,
           t.id, 'Reversal of previous transaction-item stock movement'
    FROM StoreTransaction t
    WHERE t.id = OLD.transactionId AND t.type IN ('SALE','RETURN');

    INSERT INTO InventoryMovement
        (productId, movementType, quantity, referenceTransactionId, note)
    SELECT NEW.productId,
           CASE t.type WHEN 'SALE' THEN 'SALE' ELSE 'RETURN_IN' END,
           CASE t.type WHEN 'SALE' THEN -NEW.quantity ELSE NEW.quantity END,
           t.id, 'Replacement transaction-item stock movement'
    FROM StoreTransaction t
    WHERE t.id = NEW.transactionId AND t.type IN ('SALE','RETURN');
END;

DROP TRIGGER IF EXISTS trg_item_inventory_delete;
CREATE TRIGGER trg_item_inventory_delete
AFTER DELETE ON TransactionItem
FOR EACH ROW
BEGIN
    INSERT INTO InventoryMovement
        (productId, movementType, quantity, referenceTransactionId, note)
    SELECT OLD.productId,
           CASE t.type WHEN 'SALE' THEN 'ADJUSTMENT' ELSE 'RETURN_OUT' END,
           CASE t.type WHEN 'SALE' THEN OLD.quantity ELSE -OLD.quantity END,
           t.id, 'Reversal of deleted transaction item'
    FROM StoreTransaction t
    WHERE t.id = OLD.transactionId AND t.type IN ('SALE','RETURN');
END;

-- Outstanding credit is created automatically when a customer sale is inserted.
--DROP TRIGGER IF EXISTS trg_sale_create_ledger_credit;
--CREATE TRIGGER trg_sale_create_ledger_credit
--AFTER INSERT ON StoreTransaction
--FOR EACH ROW
--WHEN NEW.type = 'SALE' AND NEW.customerId IS NOT NULL
-- AND ROUND(NEW.totalAmount - NEW.amountPaid, 2) > 0
--BEGIN
--    INSERT INTO LedgerEntry
--        (customerId, entryType, amount, transactionId, note, source)
--    VALUES
--        (NEW.customerId, 'CREDIT', ROUND(NEW.totalAmount - NEW.amountPaid, 2),
--         NEW.id, 'Automatic credit from sale', NEW.source);
--END;
DROP TRIGGER IF EXISTS trg_sale_create_ledger_credit;

CREATE TRIGGER trg_sale_create_ledger_credit
AFTER INSERT ON StoreTransaction
WHEN NEW.type = 'SALE'
     AND NEW.customerId IS NOT NULL
     AND ROUND(NEW.totalAmount - NEW.amountPaid, 2) > 0
BEGIN
    INSERT INTO LedgerEntry (
        customerId,
        entryType,
        amount,
        transactionId,
        note,
        source,
        timestamp
    )
    VALUES (
        NEW.customerId,
        'CREDIT',
        ROUND(NEW.totalAmount - NEW.amountPaid, 2),
        NEW.id,
        'Automatic credit from sale',
        NEW.source,
        NEW.timestamp
    );
END;

DROP TRIGGER IF EXISTS trg_ledger_credit_validate;
CREATE TRIGGER trg_ledger_credit_validate
BEFORE INSERT ON LedgerEntry
FOR EACH ROW
WHEN NEW.entryType = 'CREDIT'
BEGIN
    SELECT CASE
        WHEN NEW.transactionId IS NULL
        OR NOT EXISTS (
            SELECT 1
            FROM StoreTransaction t
            WHERE t.id = NEW.transactionId
            AND t.type = 'SALE'
            AND t.customerId = NEW.customerId
        )
        THEN RAISE(ABORT, 'CREDIT must reference a SALE for the same customer')
    END;
END;

DROP TRIGGER IF EXISTS trg_payment_allocation_validate;
CREATE TRIGGER trg_payment_allocation_validate
BEFORE INSERT ON LedgerPaymentAllocation
FOR EACH ROW
BEGIN
    SELECT CASE WHEN NOT EXISTS (
        SELECT 1 FROM LedgerEntry p
        JOIN StoreTransaction t ON t.id = NEW.transactionId
        WHERE p.id = NEW.paymentEntryId AND p.entryType = 'PAYMENT'
          AND p.customerId = t.customerId AND t.type = 'SALE'
    ) THEN RAISE(ABORT, 'Allocation must match a customer PAYMENT and SALE') END;

    SELECT CASE WHEN ROUND((
        SELECT COALESCE(SUM(a.amount), 0) FROM LedgerPaymentAllocation a
        WHERE a.paymentEntryId = NEW.paymentEntryId
    ) + NEW.amount, 2) > ROUND((
        SELECT -p.amount FROM LedgerEntry p WHERE p.id = NEW.paymentEntryId
    ), 2) THEN RAISE(ABORT, 'Allocation exceeds the payment amount') END;

    SELECT CASE WHEN ROUND(NEW.amount, 2) > ROUND((
        SELECT t.totalAmount - t.amountPaid FROM StoreTransaction t
        WHERE t.id = NEW.transactionId
    ), 2) THEN RAISE(ABORT, 'Allocation exceeds the sale outstanding amount') END;
END;

DROP TRIGGER IF EXISTS trg_payment_allocation_apply;
CREATE TRIGGER trg_payment_allocation_apply
AFTER INSERT ON LedgerPaymentAllocation
FOR EACH ROW
BEGIN
    UPDATE StoreTransaction SET amountPaid = ROUND(amountPaid + NEW.amount, 2)
    WHERE id = NEW.transactionId;
END;

DROP TRIGGER IF EXISTS trg_payment_allocation_no_update;
CREATE TRIGGER trg_payment_allocation_no_update
BEFORE UPDATE ON LedgerPaymentAllocation
BEGIN
    SELECT RAISE(ABORT, 'Payment allocations are immutable');
END;

DROP TRIGGER IF EXISTS trg_payment_allocation_no_delete;
CREATE TRIGGER trg_payment_allocation_no_delete
BEFORE DELETE ON LedgerPaymentAllocation
BEGIN
    SELECT RAISE(ABORT, 'Payment allocations are immutable');
END;

DROP TRIGGER IF EXISTS trg_ledger_no_update;
CREATE TRIGGER trg_ledger_no_update
BEFORE UPDATE ON LedgerEntry
BEGIN
    SELECT RAISE(ABORT, 'LedgerEntry is immutable; insert a correcting entry');
END;

DROP TRIGGER IF EXISTS trg_ledger_no_delete;
CREATE TRIGGER trg_ledger_no_delete
BEFORE DELETE ON LedgerEntry
BEGIN
    SELECT RAISE(ABORT, 'LedgerEntry is immutable; insert a correcting entry');
END;

-- updatedAt maintenance. The extra "<> CURRENT_TIMESTAMP" test stops infinite trigger
-- recursion if recursive_triggers is ever turned on and the row was touched this same second.
DROP TRIGGER IF EXISTS trg_product_touch;
CREATE TRIGGER trg_product_touch AFTER UPDATE ON Product
FOR EACH ROW WHEN NEW.updatedAt = OLD.updatedAt AND OLD.updatedAt <> CURRENT_TIMESTAMP
BEGIN UPDATE Product SET updatedAt = CURRENT_TIMESTAMP WHERE id = NEW.id; END;

DROP TRIGGER IF EXISTS trg_customer_touch;
CREATE TRIGGER trg_customer_touch AFTER UPDATE ON Customer
FOR EACH ROW WHEN NEW.updatedAt = OLD.updatedAt AND OLD.updatedAt <> CURRENT_TIMESTAMP
BEGIN UPDATE Customer SET updatedAt = CURRENT_TIMESTAMP WHERE id = NEW.id; END;

-- =====================================================================
-- VIEWS (dropped + recreated)
-- =====================================================================

DROP VIEW IF EXISTS v_CustomerBalance;
CREATE VIEW v_CustomerBalance AS
SELECT c.id AS customerId, c.name, c.phone, c.creditLimit,
       ROUND(COALESCE(SUM(l.amount), 0), 2) + 0.0 AS balance  -- '+ 0.0' turns -0.0 into 0.0
FROM Customer c
LEFT JOIN LedgerEntry l ON l.customerId = c.id
WHERE c.isActive = 1
GROUP BY c.id;

DROP VIEW IF EXISTS v_LowStock;
CREATE VIEW v_LowStock AS
SELECT id AS productId, name, unit, stockQuantity, lowStockThreshold
FROM Product
WHERE isActive = 1 AND stockQuantity <= lowStockThreshold;

DROP VIEW IF EXISTS v_DailySales;
CREATE VIEW v_DailySales AS
WITH sales_by_day AS (
    SELECT date(timestamp, 'localtime') AS day,
           COUNT(*) AS transactionCount,
           ROUND(SUM(totalAmount), 2) AS totalSales,
           ROUND(SUM(totalAmount - amountPaid), 2) AS creditGiven
    FROM StoreTransaction
    WHERE type = 'SALE'
    GROUP BY date(timestamp, 'localtime')
), initial_collections_by_day AS (
    SELECT date(t.timestamp, 'localtime') AS day,
           ROUND(SUM(t.amountPaid - COALESCE(a.allocated, 0)), 2) AS cashCollected
    FROM StoreTransaction t
    LEFT JOIN (
        SELECT transactionId, SUM(amount) AS allocated
        FROM LedgerPaymentAllocation GROUP BY transactionId
    ) a ON a.transactionId = t.id
    WHERE t.type = 'SALE'
    GROUP BY date(t.timestamp, 'localtime')
), later_payments_by_day AS (
    SELECT date(p.timestamp, 'localtime') AS day,
           ROUND(SUM(-p.amount), 2) AS cashCollected
    FROM LedgerEntry p
    WHERE p.entryType = 'PAYMENT'
    GROUP BY date(p.timestamp, 'localtime')
), cash_by_day AS (
    SELECT day, SUM(cashCollected) AS cashCollected
    FROM (
        SELECT day, cashCollected FROM initial_collections_by_day
        UNION ALL
        SELECT day, cashCollected FROM later_payments_by_day
    )
    GROUP BY day
), all_days AS (
    SELECT day FROM sales_by_day
    UNION SELECT day FROM cash_by_day
)
SELECT d.day,
       COALESCE(s.transactionCount, 0) AS transactionCount,
       COALESCE(s.totalSales, 0) AS totalSales,
       COALESCE(p.cashCollected, 0) AS cashCollected,
       COALESCE(s.creditGiven, 0) AS creditGiven
FROM all_days d
LEFT JOIN sales_by_day s ON s.day = d.day
LEFT JOIN cash_by_day p ON p.day = d.day;

DROP VIEW IF EXISTS v_ProductSales;
CREATE VIEW v_ProductSales AS
SELECT i.productId, p.name,
       SUM(CASE WHEN t.type = 'SALE' THEN i.quantity
                WHEN t.type = 'RETURN' THEN -i.quantity ELSE 0 END) AS unitsSold,
       ROUND(SUM(CASE WHEN t.type = 'SALE' THEN i.quantity * i.unitPrice
                      WHEN t.type = 'RETURN' THEN -i.quantity * i.unitPrice ELSE 0 END), 2) AS revenue,
       ROUND(SUM(CASE WHEN t.type = 'SALE' THEN i.quantity * (i.unitPrice - i.unitCost)
                      WHEN t.type = 'RETURN' THEN -i.quantity * (i.unitPrice - i.unitCost) ELSE 0 END), 2) AS profit
FROM TransactionItem i
JOIN StoreTransaction t ON t.id = i.transactionId
JOIN Product p ON p.id = i.productId
WHERE t.type IN ('SALE','RETURN')
GROUP BY i.productId;

DROP VIEW IF EXISTS v_StoreTransaction;
CREATE VIEW v_StoreTransaction AS
SELECT t.*,
       ROUND(t.totalAmount + t.discount, 2) AS subtotal,
       CASE WHEN ROUND(t.totalAmount - t.amountPaid, 2) <= 0 THEN 'PAID'
            WHEN t.amountPaid <= 0 THEN 'UNPAID'
            ELSE 'PARTIAL' END AS paymentStatus
FROM StoreTransaction t;

DROP VIEW IF EXISTS v_TransactionItemDetail;
CREATE VIEW v_TransactionItemDetail AS
SELECT i.*, p.name AS productName,
       ROUND(i.quantity * i.unitPrice, 2) AS lineTotal
FROM TransactionItem i
JOIN Product p ON p.id = i.productId;
