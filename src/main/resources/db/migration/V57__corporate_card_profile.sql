-- V57: Card configurations (Masters) and the link from a corporate card to the configuration it was onboarded from.
--
-- A card configuration is a kind of corporate card the company holds (e.g. "HDFC Corporate Visa - Named"): card type,
-- network, issuing bank, currency (Currency master) and, for a pooled card, an optional cost center (Cost Center
-- master), plus a default credit limit. Onboarding a card from one fills those fields.
--
-- Flyway is disabled for this service and ddl-auto=update creates the table and the nullable column by itself; this
-- file records them. Additive only: one new table and one new nullable column. No existing data is changed; older
-- code ignores both.
-- Rollback: ALTER TABLE corporate_card DROP FOREIGN KEY fk_corporate_card_profile, DROP COLUMN card_profile_id;
--           DROP TABLE corporate_card_profile;

CREATE TABLE corporate_card_profile (
    profile_id           BINARY(16)     NOT NULL PRIMARY KEY,
    name                 VARCHAR(100)   NOT NULL,
    card_type            VARCHAR(20)    NOT NULL,
    network              VARCHAR(20)    NOT NULL,
    issuing_bank         VARCHAR(100)   NOT NULL,
    currency_id          BINARY(16)     NULL,
    cost_center_id       BINARY(16)     NULL,
    default_credit_limit DECIMAL(19, 4) NULL,
    active               BIT            NOT NULL DEFAULT 1,
    notes                VARCHAR(500)   NULL,
    created_by           VARCHAR(255)   NULL,
    created_at           DATETIME(6)    NULL,
    updated_at           DATETIME(6)    NULL,
    CONSTRAINT uk_corporate_card_profile_name UNIQUE (name),
    CONSTRAINT fk_card_profile_currency FOREIGN KEY (currency_id) REFERENCES currency (currency_id),
    CONSTRAINT fk_card_profile_cost_center FOREIGN KEY (cost_center_id) REFERENCES cost_center (cost_center_id)
);

ALTER TABLE corporate_card
    ADD COLUMN card_profile_id BINARY(16) NULL,
    ADD CONSTRAINT fk_corporate_card_profile FOREIGN KEY (card_profile_id) REFERENCES corporate_card_profile (profile_id);
