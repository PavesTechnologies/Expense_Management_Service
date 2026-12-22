-- DEV ONLY. Seeds one cash advance for Sindhu Yanala (5100014): money needed by 10 Dec 2026, trip 12-14 Dec 2026,
-- settlement due 25 Dec 2026. Approved (manager -> Finance) and disbursed on 9 Dec, so it shows in My Advances as
-- IN_PROGRESS and can be linked to an expense report. Do not run against production.
--
--   * 30-day expense window = disbursed 2026-12-09 + 30 days, still open.
--   * Cost center budget is NOT charged (budget_fiscal_year stays NULL).
-- Rollback: dec-trip-cash-advance-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023';
SET @finance  = 'SEED-FINANCE';
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Eng
SET @adv      = UNHEX('42aeb7fb74563e1b9748e85dae85c5d4');

START TRANSACTION;

INSERT INTO cash_advance (advance_id, version, advance_number, employee_id, manager_id, title, purpose, notes,
    amount, requested_amount, approved_amount, disbursed_amount, base_amount, outstanding_balance,
    carried_in_amount, carried_out_amount, currency_id, cost_center_id, status, request_type,
    needed_by_date, settlement_due_date, expected_trip_start_date, expected_trip_end_date,
    recommended_treatment, recommended_amount, manager_justification, manager_decided_by, manager_decided_at,
    disbursed_at, disbursement_mode, disbursement_payment_date, disbursement_reference,
    disbursement_transfer_details, disbursement_acknowledged_by,
    disbursement_confirmation_note, expense_deadline_reopened, created_at, updated_at)
VALUES
(@adv, 0, 'ADV-2026-2027-92A718BB', @emp, @mgr,
    '[SEED] December business trip', 'Business trip 12-14 Dec - travel, stay and meals', 'SEED-DEC-TRIP',
    8000.0000, 8000.0000, 8000.0000, 8000.0000, 8000.0000, 8000.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW',
    '2026-12-10', '2026-12-25', '2026-12-12', '2026-12-14',
    'FULL_ADVANCE', 8000.0000, 'Approved in full for the December trip.', @mgr, '2026-12-06 11:00:00',
    '2026-12-09 12:00:00', 'BANK_TRANSFER', '2026-12-09', 'SEEDNEFT20261209', 'HDFC Bank - A/c XXXX1234', NULL,
    'Seed: bank transfer', b'0', '2026-12-05 10:00:00', '2026-12-09 12:00:00');

-- Approval trail: created, submitted, manager approval, Finance approval, disbursement.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source) VALUES
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_CREATED',   @adv, 'CashAdvance', NULL, 'DRAFT', '2026-12-05 10:00:00', @emp, 'SEED-DEC-TRIP', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_SUBMITTED', @adv, 'CashAdvance', 'DRAFT', 'SUBMITTED', '2026-12-05 10:30:00', @emp, 'SEED-DEC-TRIP', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_APPROVED',  @adv, 'CashAdvance', 'SUBMITTED', 'PENDING_FINANCE_APPROVAL', '2026-12-06 11:00:00', @mgr, 'SEED-DEC-TRIP', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_APPROVED',  @adv, 'CashAdvance', 'PENDING_FINANCE_APPROVAL', 'APPROVED', '2026-12-08 11:00:00', @finance, 'SEED-DEC-TRIP', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_DISBURSED', @adv, 'CashAdvance', 'APPROVED', 'IN_PROGRESS', '2026-12-09 12:00:00', @finance, 'SEED-DEC-TRIP', 'SEED');

COMMIT;

-- Check:
-- SELECT advance_number, title, status, amount, needed_by_date, expected_trip_start_date, expected_trip_end_date, settlement_due_date
-- FROM cash_advance WHERE notes = 'SEED-DEC-TRIP';
