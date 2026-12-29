-- V52: Corporate cards (master, assignment history) and the card used on a company-card expense line.
--
-- Only the last four digits of a card are stored. The full number, CVV and expiry are never stored.
-- A card has at most one open assignment (assigned_to IS NULL); that rule, and the non-overlap of periods, are
-- enforced in CorporateCardServiceImpl because MySQL cannot express "unique where assigned_to is null".
--
-- Everything here is additive: two new tables and one new nullable column. No existing data is changed.
-- Rollback: ALTER TABLE expense_line_item DROP FOREIGN KEY fk_line_item_corporate_card, DROP COLUMN corporate_card_id;
--           DROP TABLE corporate_card_assignment; DROP TABLE corporate_card;

CREATE TABLE corporate_card (
    card_id        BINARY(16)     NOT NULL PRIMARY KEY,
    nickname       VARCHAR(100)   NOT NULL,
    last_four      VARCHAR(4)     NOT NULL,
    network        VARCHAR(20)    NOT NULL,
    issuing_bank   VARCHAR(100)   NOT NULL,
    card_type      VARCHAR(20)    NOT NULL,
    gl_account_id  BINARY(16)     NOT NULL,
    currency_id    BINARY(16)     NULL,
    credit_limit   DECIMAL(19, 4) NULL,
    status         VARCHAR(20)    NOT NULL,
    status_reason  VARCHAR(500)   NULL,
    notes          VARCHAR(500)   NULL,
    created_by     VARCHAR(255)   NULL,
    created_at     DATETIME(6)    NULL,
    updated_at     DATETIME(6)    NULL,
    CONSTRAINT uk_corporate_card_nickname UNIQUE (nickname),
    CONSTRAINT fk_corporate_card_gl_account FOREIGN KEY (gl_account_id) REFERENCES gl_account (gl_account_id),
    CONSTRAINT fk_corporate_card_currency FOREIGN KEY (currency_id) REFERENCES currency (currency_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE corporate_card_assignment (
    assignment_id    BINARY(16)   NOT NULL PRIMARY KEY,
    card_id          BINARY(16)   NOT NULL,
    employee_id      VARCHAR(255) NOT NULL,
    assigned_from    DATE         NOT NULL,
    assigned_to      DATE         NULL,
    assigned_by      VARCHAR(255) NOT NULL,
    assigned_at      DATETIME(6)  NOT NULL,
    notes            VARCHAR(500) NULL,
    unassigned_by    VARCHAR(255) NULL,
    unassigned_at    DATETIME(6)  NULL,
    unassign_reason  VARCHAR(500) NULL,
    CONSTRAINT fk_card_assignment_card FOREIGN KEY (card_id) REFERENCES corporate_card (card_id),
    INDEX idx_card_assignment_card (card_id),
    INDEX idx_card_assignment_employee (employee_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE expense_line_item
    ADD COLUMN corporate_card_id BINARY(16) NULL,
    ADD CONSTRAINT fk_line_item_corporate_card FOREIGN KEY (corporate_card_id) REFERENCES corporate_card (card_id);
