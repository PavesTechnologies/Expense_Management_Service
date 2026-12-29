-- V56: Optional dedicated cost center on a pooled corporate card.
--
-- A pooled card may bill one cost center (e.g. a "Marketing Events" card always bills Marketing). When it is NULL the
-- card's spend takes the cost center of the trip it is checked out for; a named card's spend takes the holder's home
-- cost center. Both defaults are worked out in code, so nothing else is stored.
--
-- Flyway is disabled for this service and ddl-auto=update adds this nullable column by itself; this file records it.
-- Additive only: one new nullable column. No existing data is changed; older code ignores the column.
-- Rollback: ALTER TABLE corporate_card DROP FOREIGN KEY fk_corporate_card_cost_center, DROP COLUMN cost_center_id;

ALTER TABLE corporate_card
    ADD COLUMN cost_center_id BINARY(16) NULL,
    ADD CONSTRAINT fk_corporate_card_cost_center FOREIGN KEY (cost_center_id) REFERENCES cost_center (cost_center_id);
