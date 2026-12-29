-- Documentation only (Flyway is disabled; Hibernate ddl-auto=update creates this table).
-- How a cost center budget is divided: company cards (handed out as the limits of the cost center's
-- active cards), liquid cash (cash advances + employee-paid expenses) and a reserve. Tracking only.
CREATE TABLE IF NOT EXISTS cost_center_budget_allocation (
    allocation_id        BINARY(16)    NOT NULL PRIMARY KEY,
    budget_id            BINARY(16)    NOT NULL,
    cards_percent        DECIMAL(5,2)  NOT NULL,
    liquid_cash_percent  DECIMAL(5,2)  NOT NULL,
    reserve_percent      DECIMAL(5,2)  NOT NULL,
    updated_by           VARCHAR(100),
    updated_at           DATETIME(6)   NOT NULL,
    CONSTRAINT uk_budget_allocation_budget UNIQUE (budget_id),
    CONSTRAINT fk_budget_allocation_budget FOREIGN KEY (budget_id) REFERENCES cost_center_budget (budget_id)
);
-- Rollback: DROP TABLE cost_center_budget_allocation;
