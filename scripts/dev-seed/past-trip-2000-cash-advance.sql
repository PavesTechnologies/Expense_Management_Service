-- DEV ONLY. Seeds one cash advance for Sindhu Yanala (5100014) on 2026-12-01: approved (manager -> Finance),
-- disbursed, trip already over, settlement due date in the future. Do not run against production.
--
--   * Trip cost / advance amount: 2000 INR.
--   * Status IN_PROGRESS (approved and disbursed, linkable to an expense report).
--   * Trip 23-25 Nov 2026, so the 30-day expense window (trip end + 30 days = 25 Dec) is still open.
--   * needed_by_date = 2026-11-26; settlement_due_date = 2026-12-25 (future, the last day of the expense window).
--   * Cost center budget is NOT charged (budget_fiscal_year stays NULL).
-- Rollback: past-trip-2000-cash-advance-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023';
SET @finance  = '5100031'; -- Jagadish Reddy Pannala (Finance), so the advance shows on his Finance page
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Eng
SET @adv      = UNHEX('b72b59af32da456997ee3e3b31e54dd3');

START TRANSACTION;

INSERT INTO cash_advance (advance_id, version, advance_number, employee_id, manager_id, title, purpose, notes,
    amount, requested_amount, approved_amount, disbursed_amount, base_amount, outstanding_balance,
    carried_in_amount, carried_out_amount, currency_id, cost_center_id, status, request_type,
    outstanding_amount_snapshot, total_advance_allocation, employee_justification,
    needed_by_date, settlement_due_date, expected_trip_start_date, expected_trip_end_date,
    recommended_treatment, recommended_amount, manager_justification, manager_decided_by, manager_decided_at,
    disbursed_at, disbursement_mode, disbursement_payment_date, disbursement_reference,
    disbursement_transfer_details, disbursement_payee_upi_id, disbursement_acknowledged_by,
    disbursement_confirmation_note, expense_deadline_reopened, created_at, updated_at)
VALUES
-- P: Hyderabad client workshop, 2000 INR, UPI. Trip 23-25 Nov. Needed by 26 Nov. Settle by 25 Dec.
(@adv, 0, 'ADV-2026-2027-38A06186', @emp, @mgr,
    'Hyderabad client workshop', 'Client workshop - local travel, stay and meals', 'SEED-1201 P',
    2000.0000, 2000.0000, 2000.0000, 2000.0000, 2000.0000, 2000.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 0.0000, 2000.0000, 'Short client visit, no other open advances.',
    '2026-11-26', '2026-12-25', '2026-11-23', '2026-11-25',
    'FULL_ADVANCE', 2000.0000, 'Approved in full for client visit.', @mgr, '2026-11-19 11:00:00',
    '2026-11-21 12:00:00', 'UPI', '2026-11-21', 'SEEDUPI20261121', NULL, 'sindhu.seed@upi', NULL,
    'Seed: UPI payment', b'0', '2026-11-18 10:00:00', '2026-11-21 12:00:00');

-- Approval trail: created, submitted, manager approval, Finance approval, disbursement.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
SELECT UNHEX(REPLACE(UUID(), '-', '')), e.action, @adv, 'CashAdvance', e.old_value, e.new_value,
       e.performed_at, e.performed_by, 'SEED-1201 P', 'SEED'
FROM (
    SELECT 'CASH_ADVANCE_CREATED' action, NULL old_value, 'DRAFT' new_value, TIMESTAMP('2026-11-18', '10:00:00') performed_at, @emp performed_by
    UNION ALL SELECT 'CASH_ADVANCE_SUBMITTED', 'DRAFT', 'SUBMITTED', TIMESTAMP('2026-11-18', '10:30:00'), @emp
    UNION ALL SELECT 'CASH_ADVANCE_APPROVED', 'SUBMITTED', 'PENDING_FINANCE_APPROVAL', TIMESTAMP('2026-11-19', '11:00:00'), @mgr
    UNION ALL SELECT 'CASH_ADVANCE_APPROVED', 'PENDING_FINANCE_APPROVAL', 'APPROVED', TIMESTAMP('2026-11-20', '11:00:00'), @finance
    UNION ALL SELECT 'CASH_ADVANCE_DISBURSED', 'APPROVED', 'IN_PROGRESS', TIMESTAMP('2026-11-21', '12:00:00'), @finance
) e;

COMMIT;

-- Check:
-- SELECT advance_number, title, status, amount, expected_trip_start_date, expected_trip_end_date, settlement_due_date
-- FROM cash_advance WHERE notes = 'SEED-1201 P';
