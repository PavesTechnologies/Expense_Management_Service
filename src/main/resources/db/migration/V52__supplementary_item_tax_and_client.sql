-- V52: Supplementary claim expenses carry the same tax and client fields as an expense report line item:
-- tax code and calculated / final tax with the reason it differs, the supplier GSTIN and invoice number from the bill,
-- and client billable with its project and client. Cost center and currency stay the original report's (unchanged).
--
-- Each addition is guarded, so databases where ddl-auto already created the column are not affected.

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_code_id BINARY(16) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_code_id');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_code VARCHAR(50) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_code');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_rate_percent DECIMAL(9, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_rate_percent');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN calculated_tax_amount DECIMAL(19, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'calculated_tax_amount');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_amount DECIMAL(19, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_amount');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN net_amount DECIMAL(19, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'net_amount');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_source VARCHAR(30) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_source');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN tax_override_reason VARCHAR(500) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'tax_override_reason');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN itc_recoverable_percent DECIMAL(9, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'itc_recoverable_percent');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN recoverable_tax_amount DECIMAL(19, 4) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'recoverable_tax_amount');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN supplier_gstin VARCHAR(15) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'supplier_gstin');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN invoice_number VARCHAR(60) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'invoice_number');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN client_billable BIT(1) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'client_billable');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN project_id BINARY(16) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'project_id');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN resolved_client_id BINARY(16) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'resolved_client_id');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(COUNT(*) = 0, 'ALTER TABLE supplementary_claim_item ADD COLUMN resolved_client_name VARCHAR(255) NULL', 'SELECT 1') FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'supplementary_claim_item' AND COLUMN_NAME = 'resolved_client_name');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

