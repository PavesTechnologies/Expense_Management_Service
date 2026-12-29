-- DEV ONLY. Seeds two past corporate-card trips for Sindhu Yanala (5100014) on 2026-12-18, so company-card line items
-- can be added and the report taken through approvals. Do not run against production.
--
--   * Two cash advances, status IN_PROGRESS (manager -> Finance approved, cash disbursed).
--       T: Pune 1-4 Dec 2026, settle by 3 Jan 2027.   U: Delhi 14-17 Dec 2026, settle by 16 Jan 2027.
--   * Card request on each trip (requested + manager approved), served by Finance with a new SHARED_POOL card
--     ([SEED] Pool card T / U). Fresh cards because Sindhu's other cards overlap these dates.
--   * Each card: assigned from the trip start, linked to that trip, spend limit set, NOT returned yet, and due back
--     in the future (26 / 28 Dec 2026), before the settlement date as the app requires.
--   * Cost center budget is NOT charged (budget_fiscal_year stays NULL).
-- Rollback: december-past-trip-corporate-cards-2-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023';
SET @finance  = '5100031'; -- Jagadish Reddy Pannala (Finance)
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Eng
SET @gl       = (SELECT gl_account_id FROM corporate_card WHERE nickname = 'ttk'); -- same GL as the existing card

SET @adv_t  = UNHEX('9e31d243400f4ede8398432dcdb8cfed');
SET @adv_u  = UNHEX('e7cb778aa5b3497d8df32632a34258ae');
SET @card_t = UNHEX('8b118532a0b14a1eb3fa6ab3f3dc7f05');
SET @card_u = UNHEX('9bf1c1f182c54c0c8121e577fba189b5');
SET @asg_t  = UNHEX('645bb627a11b4cbbb409e7bb6598dfd0');
SET @asg_u  = UNHEX('0526d94ffd394db6a7ac4fbabe519a3b');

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
-- R: Pune client onboarding. 1500 INR cash for local travel; flights/hotel on card R. Trip 1-4 Dec.
(@adv_t, 0, 'ADV-2026-2027-5EED1219', @emp, @mgr,
    '[SEED] Pune client onboarding (company card)', 'Client onboarding - flights and hotel on company card, cash for local travel', 'SEED-1218 T',
    1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 0.0000, 1500.0000, 'Flights and hotel go on the company card.',
    '2026-11-30', '2027-01-03', '2026-12-01', '2026-12-04',
    'FULL_ADVANCE', 1500.0000, 'Approved; travel and stay on company card.', @mgr, '2026-11-26 11:00:00',
    '2026-11-28 12:00:00', 'UPI', '2026-11-28', 'SEEDUPI20261128', NULL, 'sindhu.seed@upi', NULL,
    'Seed: UPI payment', b'0', '2026-11-25 10:00:00', '2026-11-28 12:00:00'),

-- S: Delhi partner summit. 1500 INR cash for meals; flights/hotel on card S. Trip 14-17 Dec.
(@adv_u, 0, 'ADV-2026-2027-5EED1220', @emp, @mgr,
    '[SEED] Delhi partner summit (company card)', 'Partner summit - flights and hotel on company card, cash for meals', 'SEED-1218 U',
    1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 1500.0000, 1500.0000, 'Separate trip; flights and hotel go on the company card.',
    '2026-12-13', '2027-01-16', '2026-12-14', '2026-12-17',
    'FULL_ADVANCE', 1500.0000, 'Approved; travel and stay on company card.', @mgr, '2026-12-10 11:00:00',
    '2026-12-12 12:00:00', 'CASH', '2026-12-12', NULL, NULL, NULL, 'Sindhu Yanala',
    'Seed: cash handed over', b'0', '2026-12-09 10:00:00', '2026-12-12 12:00:00');

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id)
VALUES
(@card_t, 'SHARED_POOL', '2026-11-25 09:00:00', @finance, 200000.0000, 'Kotak Bank', '7705', 'VISA',
    '[SEED] Pool card T', 'SEED-1218 T', 'ACTIVE', NULL, '2026-11-25 09:00:00', @currency, @gl),
(@card_u, 'SHARED_POOL', '2026-12-01 09:00:00', @finance, 200000.0000, 'Yes Bank', '7706', 'MASTERCARD',
    '[SEED] Pool card U', 'SEED-1218 U', 'ACTIVE', NULL, '2026-12-01 09:00:00', @currency, @gl);

-- Held from the trip start, linked to the trip, not returned (assigned_to NULL), due back in the future.
INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date, spend_limit)
VALUES
(@asg_t, @card_t, @emp, '2026-12-01', NULL, @finance, '2026-11-29 10:00:00',
    'Card request: ADV-2026-2027-5EED1219 ([SEED] Pune client onboarding (company card))', @adv_t, NULL, '2026-12-26', 25000.0000),
(@asg_u, @card_u, @emp, '2026-12-14', NULL, @finance, '2026-12-13 10:00:00',
    'Card request: ADV-2026-2027-5EED1220 ([SEED] Delhi partner summit (company card))', @adv_u, NULL, '2026-12-28', 30000.0000);

-- Card request journey (requested -> manager approved), then card created and assigned, as the app writes them.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_t, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1219 ([SEED] Pune client onboarding (company card)). Amount needed on card: INR 25000',
    '2026-11-25 10:45:00', @emp, 'SEED-1218 T', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_t, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-11-26 11:05:00', @mgr, 'SEED-1218 T', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_u, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1220 ([SEED] Delhi partner summit (company card)). Amount needed on card: INR 30000',
    '2026-12-09 10:45:00', @emp, 'SEED-1218 U', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_u, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-10 11:05:00', @mgr, 'SEED-1218 U', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_t, 'CorporateCard', NULL, '[SEED] Pool card T', '2026-11-25 09:00:00', @finance, 'SEED-1218 T', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_u, 'CorporateCard', NULL, '[SEED] Pool card U', '2026-12-01 09:00:00', @finance, 'SEED-1218 U', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_t, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-01 for trip ADV-2026-2027-5EED1219 ([SEED] Pune client onboarding (company card)), due back 2026-12-26',
    '2026-11-29 10:00:00', @finance, 'SEED-1218 T', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_u, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-14 for trip ADV-2026-2027-5EED1220 ([SEED] Delhi partner summit (company card)), due back 2026-12-28',
    '2026-12-13 10:00:00', @finance, 'SEED-1218 U', 'SEED');

-- Advance approval trail: created, submitted, manager approval, Finance approval, disbursement.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
SELECT UNHEX(REPLACE(UUID(), '-', '')), e.action, e.advance_id, 'CashAdvance', e.old_value, e.new_value,
       e.performed_at, e.performed_by, e.reason, 'SEED'
FROM (
    SELECT @adv_t advance_id, 'SEED-1218 T' reason, '2026-11-25' d1, '2026-11-26' d2, '2026-11-27' d3, '2026-11-28' d4
    UNION ALL SELECT @adv_u, 'SEED-1218 U', '2026-12-09', '2026-12-10', '2026-12-11', '2026-12-12'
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
-- FROM cash_advance WHERE notes LIKE 'SEED-1218 %';
-- SELECT c.nickname, a.assigned_from, a.assigned_to, a.expected_return_date, a.spend_limit
-- FROM corporate_card_assignment a JOIN corporate_card c ON c.card_id = a.card_id WHERE c.notes LIKE 'SEED-1218 %';
