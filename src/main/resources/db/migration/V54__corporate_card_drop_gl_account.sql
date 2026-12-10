-- V54: Corporate cards no longer carry a settlement GL account.
--
-- One GL account is used for many kinds of spend, so tying a card to one was not useful. Nothing posted to it:
-- it was only shown on the card list and in the audit text.
--
-- Flyway is disabled for this service (spring.flyway.enabled=false) and ddl-auto=update never drops columns,
-- so run this once by hand on each database.
-- Rollback: ALTER TABLE corporate_card ADD COLUMN gl_account_id BINARY(16) NULL,
--           ADD CONSTRAINT fk_corporate_card_gl_account FOREIGN KEY (gl_account_id) REFERENCES gl_account (gl_account_id);

ALTER TABLE corporate_card DROP FOREIGN KEY fk_corporate_card_gl_account;
ALTER TABLE corporate_card DROP COLUMN gl_account_id;
