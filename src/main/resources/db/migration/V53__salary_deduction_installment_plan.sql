-- V53: Installment recovery of a cash advance through salary.
--
-- salary_deduction_plan holds the plan (at most one ACTIVE per advance, enforced by the service under the advance lock);
-- salary_deduction_installment holds one row per payroll month. Each month raises an ordinary salary_deduction_request
-- when it comes due, and a request belongs to at most one installment (unique key). Only Payroll's recorded result on
-- that request changes the advance balance.
-- UUID columns are BINARY(16), as elsewhere in this schema. Guarded so databases where ddl-auto created them are unaffected.

CREATE TABLE IF NOT EXISTS salary_deduction_plan (
    plan_id       BINARY(16)     NOT NULL,
    version       BIGINT         NOT NULL,
    advance_id    BINARY(16)     NOT NULL,
    employee_id   VARCHAR(255)   NOT NULL,
    total_amount  DECIMAL(19, 4) NOT NULL,
    status        VARCHAR(20)    NOT NULL,
    created_by    VARCHAR(255)   NOT NULL,
    created_at    DATETIME(6)    NOT NULL,
    closed_at     DATETIME(6)    NULL,
    closed_by     VARCHAR(255)   NULL,
    close_reason  VARCHAR(500)   NULL,
    PRIMARY KEY (plan_id),
    KEY idx_sdp_advance_status (advance_id, status),
    CONSTRAINT fk_sdp_advance FOREIGN KEY (advance_id) REFERENCES cash_advance (advance_id)
);

CREATE TABLE IF NOT EXISTS salary_deduction_installment (
    installment_id              BINARY(16)     NOT NULL,
    plan_id                     BINARY(16)     NOT NULL,
    sequence                    INT            NOT NULL,
    payroll_month               VARCHAR(7)     NOT NULL,
    planned_amount              DECIMAL(19, 4) NOT NULL,
    carried_in_amount           DECIMAL(19, 4) NULL,
    status                      VARCHAR(20)    NOT NULL,
    salary_deduction_request_id BINARY(16)     NULL,
    requested_amount            DECIMAL(19, 4) NULL,
    actual_amount               DECIMAL(19, 4) NULL,
    requested_at                DATETIME(6)    NULL,
    settled_at                  DATETIME(6)    NULL,
    note                        VARCHAR(500)   NULL,
    PRIMARY KEY (installment_id),
    UNIQUE KEY uk_installment_request (salary_deduction_request_id),
    KEY idx_sdi_plan (plan_id),
    CONSTRAINT fk_sdi_plan FOREIGN KEY (plan_id) REFERENCES salary_deduction_plan (plan_id)
);
