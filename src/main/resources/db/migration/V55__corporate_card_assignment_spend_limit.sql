-- V55: Spending limit for one corporate card assignment (one card, one employee, one trip).
--
-- Pre-filled from the amount the employee asked for on the card request; Finance confirms or changes it when assigning,
-- and may change it later. Stored in the organization base currency. NULL means no limit, so existing assignments are
-- unaffected. Going over the limit does not block an expense; reviewers see the card as over its limit.
--
-- Additive only: one new nullable column. No existing data is changed.
-- Rollback: ALTER TABLE corporate_card_assignment DROP COLUMN spend_limit;

ALTER TABLE corporate_card_assignment
    ADD COLUMN spend_limit DECIMAL(19, 4) NULL;
