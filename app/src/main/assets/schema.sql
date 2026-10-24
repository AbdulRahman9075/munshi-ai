-- =====================================================================
-- MunshiAI - SQLite schema (single user, single shop)
-- Offline POS / inventory / khata
--
-- Conventions
--   * Money     : REAL in the MAIN currency unit (Rs 12.50 -> 12.5). Round to 2 dp in code.
--   * Currency  : ONE global currency -> AppSetting('currencyCode').
--   * Quantity  : REAL (0.5 kg, 1.25 litre).
--   * Timestamps: TEXT 'YYYY-MM-DD HH:MM:SS' in UTC (full date+time to the second).
--                 Convert with date(ts,'localtime') / datetime(ts,'localtime') for display.
--   * Booleans  : INTEGER 0/1.
--   * 'Transaction' is a reserved SQL word -> table is StoreTransaction.
--   * Foreign keys must be enabled on EVERY connection (done in DatabaseHelper.onConfigure).
--   * Derived values are NOT stored (subtotal, paymentStatus, line totals, product name on
--     line items); see v_StoreTransaction and v_TransactionItemDetail.
-- =====================================================================

PRAGMA foreign_keys = ON;

-- ---------------------------------------------------------------------
-- AppSetting : key/value settings for the app and the shop
-- Seeded: currencyCode, currencySymbol, shopName.
-- Optional keys the app may add later: shopNameUrdu, shopAddress, shopPhone,
--   receiptHeader, receiptFooter.
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS AppSetting (
    key        TEXT PRIMARY KEY,
    value      TEXT NOT NULL,
    updatedAt  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT OR IGNORE INTO AppSetting (key, value) VALUES
    ('currencyCode',   'PKR'),   -- ISO 4217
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
    unit               TEXT NOT NULL DEFAULT 'pcs',          -- pcs, kg, g, litre, packet, dozen...
    sellingPrice       REAL NOT NULL CHECK (sellingPrice >= 0),
    costPrice          REAL NOT NULL DEFAULT 0 CHECK (costPrice >= 0),
    stockQuantity      REAL NOT NULL DEFAULT 0,
    lowStockThreshold  REAL NOT NULL DEFAULT 0 CHECK (lowStockThreshold >= 0),
    isActive           INTEGER NOT NULL DEFAULT 1 CHECK (isActive IN (0,1)),   -- soft delete keeps history valid
    createdAt          TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updatedAt          TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_product_name_unit ON Product(name, unit) WHERE isActive = 1;
CREATE INDEX IF NOT EXISTS idx_product_category ON Product(categoryId);

-- 'doodh', 'dodh', 'milk', 'دودھ' -> same Product (core of AI entity resolution)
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
    address      TEXT,                                -- disambiguates two 'Aslam's
    creditLimit  REAL CHECK (creditLimit IS NULL OR creditLimit >= 0),   -- NULL = no limit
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
--   CREDIT_SALE intent = SALE + customerId + amountPaid < totalAmount
--   subtotal and paymentStatus are NOT stored: see v_StoreTransaction
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS StoreTransaction (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    receiptNo    TEXT UNIQUE,
    type         TEXT NOT NULL CHECK (type IN ('SALE','PURCHASE','RETURN')),
    customerId   INTEGER REFERENCES Customer(id) ON DELETE SET NULL,     -- NULL = walk-in
    discount     REAL NOT NULL DEFAULT 0 CHECK (discount >= 0),          -- also covers rounding off
    totalAmount  REAL NOT NULL CHECK (totalAmount >= 0),                 -- sum of lines - discount
    amountPaid   REAL NOT NULL DEFAULT 0 CHECK (amountPaid >= 0),
    source       TEXT NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','AI_TEXT','AI_VOICE')),
    notes        TEXT,
    timestamp    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- can't owe money anonymously
    CHECK (type <> 'SALE' OR customerId IS NOT NULL OR amountPaid >= totalAmount)
);
CREATE INDEX IF NOT EXISTS idx_txn_timestamp ON StoreTransaction(timestamp);
CREATE INDEX IF NOT EXISTS idx_txn_customer  ON StoreTransaction(customerId);

-- ---------------------------------------------------------------------
-- TransactionItem (line items; unitPrice/unitCost are SNAPSHOTS at time of sale)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS TransactionItem (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    transactionId  INTEGER NOT NULL REFERENCES StoreTransaction(id) ON DELETE CASCADE,
    productId      INTEGER NOT NULL REFERENCES Product(id),
    quantity       REAL NOT NULL CHECK (quantity > 0),
    unitPrice      REAL NOT NULL CHECK (unitPrice >= 0),                 -- snapshot: price actually charged
    unitCost       REAL NOT NULL DEFAULT 0 CHECK (unitCost >= 0)         -- snapshot: cost at time of sale
);
CREATE INDEX IF NOT EXISTS idx_item_txn     ON TransactionItem(transactionId);
CREATE INDEX IF NOT EXISTS idx_item_product ON TransactionItem(productId);

-- ---------------------------------------------------------------------
-- InventoryMovement (append-only audit trail)
--   quantity is SIGNED: negative = out, positive = in.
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
--   amount SIGNED: +ve = customer owes more (CREDIT), -ve = customer paid (PAYMENT)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS LedgerEntry (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    customerId     INTEGER NOT NULL REFERENCES Customer(id),
    entryType      TEXT NOT NULL CHECK (entryType IN ('CREDIT','PAYMENT','ADJUSTMENT')),
    amount         REAL NOT NULL CHECK (amount <> 0),
    transactionId  INTEGER REFERENCES StoreTransaction(id) ON DELETE SET NULL,
    paymentMethod  TEXT CHECK (paymentMethod IS NULL OR
                       paymentMethod IN ('CASH','EASYPAISA','JAZZCASH','BANK','OTHER')),
    note           TEXT,
    source         TEXT NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','AI_TEXT','AI_VOICE')),
    timestamp      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((entryType = 'CREDIT'  AND amount > 0) OR
           (entryType = 'PAYMENT' AND amount < 0) OR
           (entryType = 'ADJUSTMENT'))
);
CREATE INDEX IF NOT EXISTS idx_ledger_customer ON LedgerEntry(customerId, timestamp);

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
    inferenceLatencyMs  INTEGER,       -- SLM only (NFR2 target <= 3000)
    totalLatencyMs      INTEGER,
    userCorrected       INTEGER NOT NULL DEFAULT 0 CHECK (userCorrected IN (0,1)),
    transactionId       INTEGER REFERENCES StoreTransaction(id) ON DELETE SET NULL,
    createdAt           TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ailog_intent ON AiCommandLog(parsedIntent, status);

-- =====================================================================
-- TRIGGERS
-- =====================================================================

-- Stock changes ONLY by inserting an InventoryMovement. Never UPDATE stockQuantity directly.
CREATE TRIGGER IF NOT EXISTS trg_movement_apply_stock
AFTER INSERT ON InventoryMovement
BEGIN
    UPDATE Product
       SET stockQuantity = stockQuantity + NEW.quantity
     WHERE id = NEW.productId;
END;

-- updatedAt maintenance
CREATE TRIGGER IF NOT EXISTS trg_product_touch AFTER UPDATE ON Product
FOR EACH ROW WHEN NEW.updatedAt = OLD.updatedAt
BEGIN UPDATE Product SET updatedAt = CURRENT_TIMESTAMP WHERE id = NEW.id; END;

CREATE TRIGGER IF NOT EXISTS trg_customer_touch AFTER UPDATE ON Customer
FOR EACH ROW WHEN NEW.updatedAt = OLD.updatedAt
BEGIN UPDATE Customer SET updatedAt = CURRENT_TIMESTAMP WHERE id = NEW.id; END;

-- =====================================================================
-- VIEWS
-- =====================================================================

-- Khata balance per customer (+ve = customer owes the shop)
CREATE VIEW IF NOT EXISTS v_CustomerBalance AS
SELECT c.id AS customerId, c.name, c.phone, c.creditLimit,
       ROUND(COALESCE(SUM(l.amount), 0), 2) AS balance
  FROM Customer c
  LEFT JOIN LedgerEntry l ON l.customerId = c.id
 WHERE c.isActive = 1
 GROUP BY c.id;

CREATE VIEW IF NOT EXISTS v_LowStock AS
SELECT id AS productId, name, unit, stockQuantity, lowStockThreshold
  FROM Product
 WHERE isActive = 1 AND stockQuantity <= lowStockThreshold;

CREATE VIEW IF NOT EXISTS v_DailySales AS
SELECT date(t.timestamp, 'localtime')       AS day,
       COUNT(*)                             AS transactionCount,
       ROUND(SUM(t.totalAmount), 2)         AS totalSales,
       ROUND(SUM(t.amountPaid), 2)          AS cashCollected,
       ROUND(SUM(t.totalAmount - t.amountPaid), 2) AS creditGiven
  FROM StoreTransaction t
 WHERE t.type = 'SALE'
 GROUP BY day;

CREATE VIEW IF NOT EXISTS v_ProductSales AS
SELECT i.productId, p.name,
       SUM(i.quantity)                                        AS unitsSold,
       ROUND(SUM(i.quantity * i.unitPrice), 2)                AS revenue,
       ROUND(SUM(i.quantity * (i.unitPrice - i.unitCost)), 2) AS profit
  FROM TransactionItem i
  JOIN StoreTransaction t ON t.id = i.transactionId AND t.type = 'SALE'
  JOIN Product p          ON p.id = i.productId
 GROUP BY i.productId;

-- Derived columns that are deliberately not stored
CREATE VIEW IF NOT EXISTS v_StoreTransaction AS
SELECT t.*,
       ROUND(t.totalAmount + t.discount, 2) AS subtotal,
       CASE WHEN t.amountPaid >= t.totalAmount THEN 'PAID'
            WHEN t.amountPaid <= 0             THEN 'UNPAID'
            ELSE 'PARTIAL' END              AS paymentStatus
  FROM StoreTransaction t;

CREATE VIEW IF NOT EXISTS v_TransactionItemDetail AS
SELECT i.*, p.name AS productName,
       ROUND(i.quantity * i.unitPrice, 2) AS lineTotal
  FROM TransactionItem i
  JOIN Product p ON p.id = i.productId;
