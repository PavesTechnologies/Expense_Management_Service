-- V58: Bank master for corporate cards (Masters > Card Configuration > Banks).
--
-- Card configurations and cards keep the bank's name in issuing_bank (unchanged columns); when a bank is chosen it
-- must be an active bank from this master. Renaming a bank renames it on its configurations and cards.
--
-- Flyway is disabled for this service and ddl-auto=update creates this table by itself; this file records it.
-- CardIssuingBankSeeder fills the default banks on start-up while the table is empty.
-- Additive only: one new table. No existing data is changed.
-- Rollback: DROP TABLE card_issuing_bank;

CREATE TABLE card_issuing_bank (
    bank_id    BINARY(16)   NOT NULL PRIMARY KEY,
    bank_name  VARCHAR(100) NOT NULL,
    bank_code  VARCHAR(20)  NULL,
    active     BIT          NOT NULL DEFAULT 1,
    created_by VARCHAR(255) NULL,
    created_at DATETIME(6)  NULL,
    updated_at DATETIME(6)  NULL,
    CONSTRAINT uk_card_issuing_bank_name UNIQUE (bank_name),
    CONSTRAINT uk_card_issuing_bank_code UNIQUE (bank_code)
);
