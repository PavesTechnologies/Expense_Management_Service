-- DEV ONLY. Seeds two past corporate-card trips for Sindhu Yanala (5100014) on 2026-12-17, so company-card line items
-- can be added and the report taken through approvals. Do not run against production.
--
--   * Two cash advances, status IN_PROGRESS (manager -> Finance approved, cash disbursed).
--       R: Hyderabad 7-10 Dec 2026, settle by 9 Jan 2027.   S: Kochi 11-14 Dec 2026, settle by 13 Jan 2027.
--   * Card request on each trip (requested + manager approved), served by Finance with a new SHARED_POOL card
--     ([SEED] Pool card R / S). Fresh cards because Sindhu's other cards overlap these dates.
--   * Each card: assigned from the trip start, linked to that trip, spend limit set, NOT returned yet, and due back
--     in the future (22 / 23 Dec 2026), before the settlement date as the app requires.
--   * Cost center budget is NOT charged (budget_fiscal_year stays NULL).
-- Rollback: december-past-trip-corporate-cards-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023';
SET @finance  = '5100031'; -- Jagadish Reddy Pannala (Finance)
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Eng
SET @gl       = (SELECT gl_account_id FROM corporate_card WHERE nickname = 'ttk'); -- same GL as the existing card

SET @adv_r  = UNHEX('86ba4cbcca724ca9b48e460bb2a991f2');
SET @adv_s  = UNHEX('802f2b5c21dc4a30aa13542bb9cf2f83');
SET @card_r = UNHEX('5a0bd3716fef45a3b422f03fe74c2e32');
SET @card_s = UNHEX('8f8eaea87ca34c7a9125a37075ff460e');
SET @asg_r  = UNHEX('125b530994484d6ea726bf9aed35980f');
SET @asg_s  = UNHEX('e41eef2f43db462798c4a8127ea547b8');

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
-- R: Hyderabad client workshop. 1500 INR cash for local travel; flights/hotel on card R. Trip 7-10 Dec.
(@adv_r, 0, 'ADV-2026-2027-5EED1217', @emp, @mgr,
    '[SEED] Hyderabad client workshop (company card)', 'Client workshop - flights and hotel on company card, cash for local travel', 'SEED-1217 R',
    1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 0.0000, 1500.0000, 'Flights and hotel go on the company card.',
    '2026-12-06', '2027-01-09', '2026-12-07', '2026-12-10',
    'FULL_ADVANCE', 1500.0000, 'Approved; travel and stay on company card.', @mgr, '2026-12-02 11:00:00',
    '2026-12-04 12:00:00', 'UPI', '2026-12-04', 'SEEDUPI20261204', NULL, 'sindhu.seed@upi', NULL,
    'Seed: UPI payment', b'0', '2026-12-01 10:00:00', '2026-12-04 12:00:00'),

-- S: Kochi vendor audit. 1500 INR cash for meals; flights/hotel on card S. Trip 11-14 Dec.
(@adv_s, 0, 'ADV-2026-2027-5EED1218', @emp, @mgr,
    '[SEED] Kochi vendor audit (company card)', 'Vendor audit - flights and hotel on company card, cash for meals', 'SEED-1217 S',
    1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 1500.0000, 0.0000, 0.0000, @currency, @cc,
    'IN_PROGRESS', 'COMPLETE_NEW', 1500.0000, 1500.0000, 'Separate trip; flights and hotel go on the company card.',
    '2026-12-10', '2027-01-13', '2026-12-11', '2026-12-14',
    'FULL_ADVANCE', 1500.0000, 'Approved; travel and stay on company card.', @mgr, '2026-12-06 11:00:00',
    '2026-12-08 12:00:00', 'CASH', '2026-12-08', NULL, NULL, NULL, 'Sindhu Yanala',
    'Seed: cash handed over', b'0', '2026-12-05 10:00:00', '2026-12-08 12:00:00');

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id)
VALUES
(@card_r, 'SHARED_POOL', '2026-12-01 09:00:00', @finance, 200000.0000, 'Axis Bank', '7703', 'VISA',
    '[SEED] Pool card R', 'SEED-1217 R', 'ACTIVE', NULL, '2026-12-01 09:00:00', @currency, @gl),
(@card_s, 'SHARED_POOL', '2026-12-01 09:00:00', @finance, 200000.0000, 'SBI Card', '7704', 'MASTERCARD',
    '[SEED] Pool card S', 'SEED-1217 S', 'ACTIVE', NULL, '2026-12-01 09:00:00', @currency, @gl);

-- Held from the trip start, linked to the trip, not returned (assigned_to NULL), due back in the future.
INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date, spend_limit)
VALUES
(@asg_r, @card_r, @emp, '2026-12-07', NULL, @finance, '2026-12-05 10:00:00',
    'Card request: ADV-2026-2027-5EED1217 ([SEED] Hyderabad client workshop (company card))', @adv_r, NULL, '2026-12-22', 25000.0000),
(@asg_s, @card_s, @emp, '2026-12-11', NULL, @finance, '2026-12-09 10:00:00',
    'Card request: ADV-2026-2027-5EED1218 ([SEED] Kochi vendor audit (company card))', @adv_s, NULL, '2026-12-23', 30000.0000);

-- Card request journey (requested -> manager approved), then card created and assigned, as the app writes them.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_r, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1217 ([SEED] Hyderabad client workshop (company card)). Amount needed on card: INR 25000',
    '2026-12-01 10:45:00', @emp, 'SEED-1217 R', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_r, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-02 11:05:00', @mgr, 'SEED-1217 R', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_s, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1218 ([SEED] Kochi vendor audit (company card)). Amount needed on card: INR 30000',
    '2026-12-05 10:45:00', @emp, 'SEED-1217 S', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_s, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-06 11:05:00', @mgr, 'SEED-1217 S', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_r, 'CorporateCard', NULL, '[SEED] Pool card R', '2026-12-01 09:00:00', @finance, 'SEED-1217 R', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_s, 'CorporateCard', NULL, '[SEED] Pool card S', '2026-12-01 09:00:00', @finance, 'SEED-1217 S', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_r, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-07 for trip ADV-2026-2027-5EED1217 ([SEED] Hyderabad client workshop (company card)), due back 2026-12-22',
    '2026-12-05 10:00:00', @finance, 'SEED-1217 R', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_s, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-11 for trip ADV-2026-2027-5EED1218 ([SEED] Kochi vendor audit (company card)), due back 2026-12-23',
    '2026-12-09 10:00:00', @finance, 'SEED-1217 S', 'SEED');

-- Advance approval trail: created, submitted, manager approval, Finance approval, disbursement.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
SELECT UNHEX(REPLACE(UUID(), '-', '')), e.action, e.advance_id, 'CashAdvance', e.old_value, e.new_value,
       e.performed_at, e.performed_by, e.reason, 'SEED'
FROM (
    SELECT @adv_r advance_id, 'SEED-1217 R' reason, '2026-12-01' d1, '2026-12-02' d2, '2026-12-03' d3, '2026-12-04' d4
    UNION ALL SELECT @adv_s, 'SEED-1217 S', '2026-12-05', '2026-12-06', '2026-12-07', '2026-12-08'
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
-- FROM cash_advance WHERE notes LIKE 'SEED-1217 %';
-- SELECT c.nickname, a.assigned_from, a.assigned_to, a.expected_return_date, a.spend_limit
-- FROM corporate_card_assignment a JOIN corporate_card c ON c.card_id = a.card_id WHERE c.notes LIKE 'SEED-1217 %';
