-- DEV ONLY. Seeds two past trips for Sindhu Yanala (5100014) on 2026-12-10, each with its own company card, so
-- company-card line items can be added and the flow tested. Do not run against production.
--
--   * Two cash advances, status IN_PROGRESS (manager -> Finance approved, disbursed), trip dates in the past,
--     settlement due dates in the future (Jan 2027). Trip end + 30 days is still open on 2026-12-10.
--   * Two new SHARED_POOL cards ([SEED] Pool card P / Q), one per trip. The only existing card (ttk) is already
--     held by Sindhu, and a card's new assignment cannot start before its last return, so it cannot be reused.
--   * Each card is assigned to Sindhu from the trip start, linked to that trip (trip_cash_advance_id), due back on
--     the trip end, and NOT yet returned. It can be charged only on that trip's expense report.
--   * Cost center budget is NOT charged (budget_fiscal_year stays NULL).
-- Rollback: past-trip-company-card-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023';
SET @finance  = 'SEED-FINANCE';
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Eng
SET @gl       = (SELECT gl_account_id FROM corporate_card WHERE nickname = 'ttk'); -- same GL as the existing card

SET @adv_p  = UNHEX('2f0f51a8df534408b177732513358f91');
SET @adv_q  = UNHEX('7580740a2b3e46c186be127d1442f1c2');
SET @card_p = UNHEX('7c1b5613c5d848fc98dcea32aecb1ab6');
SET @card_q = UNHEX('e9d61c33eaf74b41a6baa6b35de98601');
SET @asg_p  = UNHEX('7646b71359c149ecb9bd21b40c23638d');
SET @asg_q  = UNHEX('16665b3a07414c24b49a072fae234b27');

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
-- P: Pune client onsite, 3000 INR cash for incidentals; card for flights/hotel. Trip 16-20 Nov. Settle by 8 Jan 2027.
(@adv_p, 0, 'ADV-2026-2027-5EED1210', @emp, @mgr,
    '[SEED] Pune client onsite (company card)', 'Client onsite - flights and hotel on company card, cash for local travel', 'SEED-1210 P',
    3000.0000, 3000.0000, 3000.0000, 3000.0000, 3000.0000, 3000.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 0.0000, 3000.0000, 'Flights and hotel go on the company card.',
    '2026-11-15', '2027-01-08', '2026-11-16', '2026-11-20',
    'FULL_ADVANCE', 3000.0000, 'Approved; travel and stay on company card.', @mgr, '2026-11-11 11:00:00',
    '2026-11-13 12:00:00', 'CASH', '2026-11-13', NULL, NULL, NULL, 'Sindhu Yanala',
    'Seed: cash handed over', b'0', '2026-11-10 10:00:00', '2026-11-13 12:00:00'),

-- Q: Chennai partner review, 2500 INR cash; card for flights/hotel. Trip 25-29 Nov. Settle by 15 Jan 2027.
(@adv_q, 0, 'ADV-2026-2027-5EED1211', @emp, @mgr,
    '[SEED] Chennai partner review (company card)', 'Partner review - flights and hotel on company card, cash for meals', 'SEED-1210 Q',
    2500.0000, 2500.0000, 2500.0000, 2500.0000, 2500.0000, 2500.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 3000.0000, 2500.0000, 'Flights and hotel go on the company card.',
    '2026-11-24', '2027-01-15', '2026-11-25', '2026-11-29',
    'FULL_ADVANCE', 2500.0000, 'Approved; travel and stay on company card.', @mgr, '2026-11-20 11:00:00',
    '2026-11-22 12:00:00', 'CASH', '2026-11-22', NULL, NULL, NULL, 'Sindhu Yanala',
    'Seed: cash handed over', b'0', '2026-11-19 10:00:00', '2026-11-22 12:00:00');

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id)
VALUES
(@card_p, 'SHARED_POOL', '2026-11-10 09:00:00', @finance, 200000.0000, 'HDFC Bank', '7701', 'VISA',
    '[SEED] Pool card P', 'SEED-1210 P', 'ACTIVE', NULL, '2026-11-10 09:00:00', @currency, @gl),
(@card_q, 'SHARED_POOL', '2026-11-10 09:00:00', @finance, 200000.0000, 'ICICI Bank', '7702', 'MASTERCARD',
    '[SEED] Pool card Q', 'SEED-1210 Q', 'ACTIVE', NULL, '2026-11-10 09:00:00', @currency, @gl);

INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date)
VALUES
(@asg_p, @card_p, @emp, '2026-11-16', NULL, @finance, '2026-11-14 10:00:00', 'SEED-1210 P', @adv_p, NULL, '2026-11-20'),
(@asg_q, @card_q, @emp, '2026-11-25', NULL, @finance, '2026-11-23 10:00:00', 'SEED-1210 Q', @adv_q, NULL, '2026-11-29');

-- Card history rows, as the app writes them.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_p, 'CorporateCard', NULL, '[SEED] Pool card P', '2026-11-10 09:00:00', @finance, 'SEED-1210 P', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_q, 'CorporateCard', NULL, '[SEED] Pool card Q', '2026-11-10 09:00:00', @finance, 'SEED-1210 Q', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_p, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-11-16 for trip ADV-2026-2027-5EED1210 ([SEED] Pune client onsite (company card)), due back 2026-11-20',
    '2026-11-14 10:00:00', @finance, 'SEED-1210 P', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_q, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-11-25 for trip ADV-2026-2027-5EED1211 ([SEED] Chennai partner review (company card)), due back 2026-11-29',
    '2026-11-23 10:00:00', @finance, 'SEED-1210 Q', 'SEED');

-- Advance approval trail: created, submitted, manager approval, Finance approval, disbursement.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
SELECT UNHEX(REPLACE(UUID(), '-', '')), e.action, e.advance_id, 'CashAdvance', e.old_value, e.new_value,
       e.performed_at, e.performed_by, e.reason, 'SEED'
FROM (
    SELECT @adv_p advance_id, 'SEED-1210 P' reason, '2026-11-10' d1, '2026-11-11' d2, '2026-11-12' d3, '2026-11-13' d4
    UNION ALL SELECT @adv_q, 'SEED-1210 Q', '2026-11-19', '2026-11-20', '2026-11-21', '2026-11-22'
) a
JOIN LATERAL (
    SELECT a.advance_id, a.reason, 'CASH_ADVANCE_CREATED' action, NULL old_value, 'DRAFT' new_value, TIMESTAMP(a.d1, '10:00:00') performed_at, @emp performed_by
    UNION ALL SELECT a.advance_id, a.reason, 'CASH_ADVANCE_SUBMITTED', 'DRAFT', 'SUBMITTED', TIMESTAMP(a.d1, '10:30:00'), @emp
    UNION ALL SELECT a.advance_id, a.reason, 'CASH_ADVANCE_APPROVED', 'SUBMITTED', 'PENDING_FINANCE_APPROVAL', TIMESTAMP(a.d2, '11:00:00'), @mgr
    UNION ALL SELECT a.advance_id, a.reason, 'CASH_ADVANCE_APPROVED', 'PENDING_FINANCE_APPROVAL', 'APPROVED', TIMESTAMP(a.d3, '11:00:00'), @finance
    UNION ALL SELECT a.advance_id, a.reason, 'CASH_ADVANCE_DISBURSED', 'APPROVED', 'IN_PROGRESS', TIMESTAMP(a.d4, '12:00:00'), @finance
) e ON TRUE;

COMMIT;

-- Check:
-- SELECT advance_number, title, status, expected_trip_start_date, expected_trip_end_date, settlement_due_date
-- FROM cash_advance WHERE notes LIKE 'SEED-1210 %';
-- SELECT c.nickname, a.assigned_from, a.assigned_to, a.expected_return_date, HEX(a.trip_cash_advance_id)
-- FROM corporate_card_assignment a JOIN corporate_card c ON c.card_id = a.card_id WHERE a.notes LIKE 'SEED-1210 %';
