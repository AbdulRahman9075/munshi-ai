-- Additive v2 migration. Existing sales, customers, stock and immutable audit rows are retained.
CREATE TABLE IF NOT EXISTS ExperimentalBatch (
    token TEXT PRIMARY KEY,
    planJson TEXT NOT NULL,
    resultJson TEXT NOT NULL,
    createdAt TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS ExperimentalReturn (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    originalSaleId INTEGER NOT NULL REFERENCES StoreTransaction(id),
    returnTransactionId INTEGER NOT NULL UNIQUE REFERENCES StoreTransaction(id),
    cashAmount REAL NOT NULL CHECK(cashAmount >= 0),
    debtReduction REAL NOT NULL CHECK(debtReduction >= 0),
    creditAmount REAL NOT NULL CHECK(creditAmount >= 0),
    scope TEXT NOT NULL,
    createdAt TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS ExperimentalReturnLine (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    returnId INTEGER NOT NULL REFERENCES ExperimentalReturn(id),
    originalItemId INTEGER NOT NULL REFERENCES TransactionItem(id),
    returnItemId INTEGER NOT NULL UNIQUE REFERENCES TransactionItem(id),
    quantity REAL NOT NULL CHECK(quantity > 0),
    amount REAL NOT NULL CHECK(amount >= 0),
    disposition TEXT NOT NULL CHECK(disposition IN ('saleable','quarantine','write_off'))
);
CREATE INDEX IF NOT EXISTS idx_return_original ON ExperimentalReturn(originalSaleId);
CREATE INDEX IF NOT EXISTS idx_return_item ON ExperimentalReturnLine(originalItemId);
CREATE TABLE IF NOT EXISTS ExperimentalPaymentReversal (
    paymentEntryId INTEGER PRIMARY KEY REFERENCES LedgerEntry(id),
    correctionEntryId INTEGER NOT NULL REFERENCES LedgerEntry(id),
    createdAt TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS ExperimentalSaleVoid (
    originalSaleId INTEGER PRIMARY KEY REFERENCES StoreTransaction(id),
    returnId INTEGER NOT NULL REFERENCES ExperimentalReturn(id)
);

-- Refund debt adjustments reduce the amount still collectible for a specific sale.
DROP VIEW IF EXISTS v_StoreTransaction;
CREATE VIEW v_StoreTransaction AS
SELECT t.*,
       ROUND(t.totalAmount + t.discount, 2) AS subtotal,
       ROUND(COALESCE((SELECT SUM(r.debtReduction) FROM ExperimentalReturn r
                       WHERE r.originalSaleId = t.id),0),2) AS refundedDebt,
       CASE WHEN ROUND(t.totalAmount - t.amountPaid - COALESCE((
           SELECT SUM(r.debtReduction) FROM ExperimentalReturn r WHERE r.originalSaleId=t.id),0),2) <= 0 THEN 'PAID'
            WHEN t.amountPaid <= 0 THEN 'UNPAID' ELSE 'PARTIAL' END AS paymentStatus
FROM StoreTransaction t;

DROP VIEW IF EXISTS v_ProductSales;
DROP VIEW IF EXISTS v_ExperimentalProductEvent;
CREATE VIEW v_ExperimentalProductEvent AS
SELECT i.productId,t.timestamp,
 CASE WHEN t.type='SALE' THEN i.quantity ELSE -i.quantity END AS units,
 CASE WHEN t.type='SALE' THEN i.quantity*i.unitPrice *
    CASE WHEN t.totalAmount+t.discount>0 THEN t.totalAmount/(t.totalAmount+t.discount) ELSE 0 END
    ELSE -i.quantity*i.unitPrice END AS revenue,
 CASE WHEN t.type='SALE' THEN i.quantity*(i.unitPrice *
    CASE WHEN t.totalAmount+t.discount>0 THEN t.totalAmount/(t.totalAmount+t.discount) ELSE 0 END - i.unitCost)
    ELSE -i.quantity*i.unitPrice + CASE WHEN COALESCE(rl.disposition,'saleable')='saleable' THEN i.quantity*i.unitCost ELSE 0 END END AS profit
FROM TransactionItem i JOIN StoreTransaction t ON t.id=i.transactionId
LEFT JOIN ExperimentalReturnLine rl ON rl.returnItemId=i.id WHERE t.type IN ('SALE','RETURN')
UNION ALL
SELECT i.productId,t.timestamp,0,
 -t.totalAmount*i.quantity*i.unitPrice / NULLIF(o.totalAmount+o.discount,0),
 -t.totalAmount*i.quantity*i.unitPrice / NULLIF(o.totalAmount+o.discount,0)
FROM ExperimentalReturn r JOIN StoreTransaction t ON t.id=r.returnTransactionId
JOIN StoreTransaction o ON o.id=r.originalSaleId JOIN TransactionItem i ON i.transactionId=o.id
WHERE r.scope='amount';
CREATE VIEW v_ProductSales AS
SELECT e.productId,p.name,SUM(e.units) AS unitsSold,ROUND(SUM(e.revenue),2) AS revenue,
 ROUND(SUM(e.profit),2) AS profit
FROM v_ExperimentalProductEvent e JOIN Product p ON p.id=e.productId GROUP BY e.productId;

DROP VIEW IF EXISTS v_DailySales;
CREATE VIEW v_DailySales AS
WITH txn AS (
 SELECT date(t.timestamp,'localtime') AS day,
   SUM(CASE WHEN t.type='SALE' THEN 1 ELSE 0 END) AS transactionCount,
   SUM(CASE WHEN t.type='SALE' THEN t.totalAmount ELSE -t.totalAmount END) AS totalSales,
   SUM(CASE WHEN t.type='SALE' THEN t.amountPaid-COALESCE(a.amount,0) ELSE -t.amountPaid END) AS cashCollected,
   SUM(CASE WHEN t.type='SALE' THEN t.totalAmount-t.amountPaid ELSE -COALESCE(r.debtReduction,0) END) AS creditGiven
 FROM StoreTransaction t
 LEFT JOIN (SELECT a.transactionId,SUM(a.amount) AS amount FROM LedgerPaymentAllocation a
   LEFT JOIN ExperimentalPaymentReversal pr ON pr.paymentEntryId=a.paymentEntryId
   WHERE pr.paymentEntryId IS NULL GROUP BY a.transactionId) a ON a.transactionId=t.id
 LEFT JOIN ExperimentalReturn r ON r.returnTransactionId=t.id
 WHERE t.type IN ('SALE','RETURN') GROUP BY day
), pays AS (
 SELECT date(l.timestamp,'localtime') AS day,SUM(-l.amount) AS cashCollected
 FROM LedgerEntry l WHERE l.entryType='PAYMENT' GROUP BY day
), reversed AS (
 SELECT date(r.createdAt,'localtime') AS day,SUM(l.amount) AS cashCollected
 FROM ExperimentalPaymentReversal r JOIN LedgerEntry l ON l.id=r.paymentEntryId GROUP BY day
), days AS (SELECT day FROM txn UNION SELECT day FROM pays UNION SELECT day FROM reversed)
SELECT d.day,COALESCE(t.transactionCount,0) AS transactionCount,
 ROUND(COALESCE(t.totalSales,0),2) AS totalSales,
 ROUND(COALESCE(t.cashCollected,0)+COALESCE(p.cashCollected,0)+COALESCE(r.cashCollected,0),2) AS cashCollected,
 ROUND(COALESCE(t.creditGiven,0),2) AS creditGiven
FROM days d LEFT JOIN txn t ON t.day=d.day LEFT JOIN pays p ON p.day=d.day LEFT JOIN reversed r ON r.day=d.day;
