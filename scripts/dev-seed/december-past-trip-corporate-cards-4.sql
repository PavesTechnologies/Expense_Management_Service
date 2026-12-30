-- DEV ONLY. Seeds two past company-card trips for Sindhu Yanala (5100014) on 2026-12-23, as card requests made from
-- Cash Advance -> Corporate Cards (a cash advance of type CORPORATE_CARD: no cash paid, nothing outstanding), so
-- company-card line items can be added and the report taken through approvals. Do not run against production.
--
--   * Y: Pune client review 15-16 Dec 2026, settle by 14 Jan 2027.  Card Y, limit INR 2000, due back 8 Jan 2027.
--     Z: Hyderabad partner meeting 21-22 Dec 2026, settle by 20 Jan 2027.  Card Z, limit INR 2000, due back 10 Jan 2027.
--   * Approvals, as the app writes them: employee requests -> reporting manager (Rama Durgam) approves -> Finance
--     (Jagadish) creates a SHARED_POOL card and assigns it to the trip. Advance status CARD_ISSUED.
--   * Cards are held from the trip start, linked to the card advance, NOT returned yet. Dates respect the app rules:
--     settlement within 30 days of the trip end; card due back after the trip end, within 30 days, and not after the
--     settlement date.
--   * Cards and card requests bill the Engineering cost center.
--   * Fresh cards because Sindhu's other cards overlap these dates. Cost center budget is NOT charged.
-- Rollback: december-past-trip-corporate-cards-4-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023'; -- Rama Durgam (reporting manager)
SET @finance  = '5100031'; -- Jagadish Reddy Pannala (Finance)
-- Looked up by code so the script works on any database (the dev RDS xms schema uses different ids).
SET @currency = (SELECT currency_id FROM currency WHERE currency_code = 'INR');
SET @cc       = (SELECT cost_center_id FROM cost_center WHERE cost_center_code = 'ENG'); -- Engineering
SET @gl       = (SELECT gl_account_id FROM gl_account WHERE gl_account_code IN ('100001', '6100') LIMIT 1); -- Travel (legacy NOT NULL column)

SET @adv_y  = UNHEX('b5dde5ed1046462095b1750406aedf07');
SET @adv_z  = UNHEX('da90746f8673412b874d4c3b036ca6aa');
SET @card_y = UNHEX('a52cebda47c442cca7987b5b9dbc1340');
SET @card_z = UNHEX('2f073572c64646bf8e8e06aa7ea2111e');
SET @asg_y  = UNHEX('680377cf4a884aaba4173624a81e1e67');
SET @asg_z  = UNHEX('f179cd731ce748008ab7b590e4624769');

START TRANSACTION;

-- The card requests: cash advances of type CORPORATE_CARD, as CorporateCardTripRequestServiceImpl creates them.
INSERT INTO cash_advance (advance_id, version, advance_number, employee_id, manager_id, title, purpose, notes,
    amount, requested_amount, base_amount, outstanding_balance, carried_in_amount, carried_out_amount,
    currency_id, cost_center_id, status, request_type, needed_by_date, settlement_due_date,
    expected_trip_start_date, expected_trip_end_date, expense_deadline_reopened, created_at, updated_at)
VALUES
(@adv_y, 0, 'ADV-2026-2027-5EED1223', @emp, @mgr,
    '[SEED] Pune client review (company card)', 'Client review - flights, hotel and local travel on company card', 'SEED-1223 Y',
    2000.0000, 2000.0000, 2000.0000, 0.0000, 0.0000, 0.0000,
    @currency, @cc, 'CARD_ISSUED', 'CORPORATE_CARD', '2026-12-14', '2027-01-14',
    '2026-12-15', '2026-12-16', b'0', '2026-12-10 10:00:00', '2026-12-14 10:00:00'),
(@adv_z, 0, 'ADV-2026-2027-5EED1224', @emp, @mgr,
    '[SEED] Hyderabad partner meeting (company card)', 'Partner meeting - flights, hotel and meals on company card', 'SEED-1223 Z',
    2000.0000, 2000.0000, 2000.0000, 0.0000, 0.0000, 0.0000,
    @currency, @cc, 'CARD_ISSUED', 'CORPORATE_CARD', '2026-12-20', '2027-01-20',
    '2026-12-21', '2026-12-22', b'0', '2026-12-17 10:00:00', '2026-12-20 10:00:00');

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id, cost_center_id)
VALUES
(@card_y, 'SHARED_POOL', '2026-12-13 09:00:00', @finance, 200000.0000, 'Federal Bank', '7710', 'MASTERCARD',
    '[SEED] Pool card Y', 'SEED-1223 Y', 'ACTIVE', NULL, '2026-12-13 09:00:00', @currency, @gl, @cc),
(@card_z, 'SHARED_POOL', '2026-12-19 09:00:00', @finance, 200000.0000, 'IDFC First Bank', '7711', 'VISA',
    '[SEED] Pool card Z', 'SEED-1223 Z', 'ACTIVE', NULL, '2026-12-19 09:00:00', @currency, @gl, @cc);

-- Held from the trip start, linked to the card advance, not returned (assigned_to NULL), due back in the future.
INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date, spend_limit)
VALUES
(@asg_y, @card_y, @emp, '2026-12-15', NULL, @finance, '2026-12-14 10:00:00',
    'Card request: ADV-2026-2027-5EED1223 ([SEED] Pune client review (company card))', @adv_y, NULL, '2027-01-08', 2000.0000),
(@asg_z, @card_z, @emp, '2026-12-21', NULL, @finance, '2026-12-20 10:00:00',
    'Card request: ADV-2026-2027-5EED1224 ([SEED] Hyderabad partner meeting (company card))', @adv_z, NULL, '2027-01-10', 2000.0000);

-- Approval trail: advance created (CARD_REQUESTED), card requested, manager approved, card created and assigned.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
-- Y
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_CREATED', @adv_y, 'CashAdvance', NULL, 'CARD_REQUESTED',
    '2026-12-10 10:00:00', @emp, 'SEED-1223 Y', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_y, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1223 ([SEED] Pune client review (company card)). Amount needed on card: INR 2000.0000',
    '2026-12-10 10:00:00', @emp, 'SEED-1223 Y', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_y, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-11 11:05:00', @mgr, 'SEED-1223 Y', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_y, 'CorporateCard', NULL, '[SEED] Pool card Y',
    '2026-12-13 09:00:00', @finance, 'SEED-1223 Y', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_y, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-15 for trip ADV-2026-2027-5EED1223 ([SEED] Pune client review (company card)), due back 2027-01-08',
    '2026-12-14 10:00:00', @finance, 'SEED-1223 Y', 'SEED'),
-- Z
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_CREATED', @adv_z, 'CashAdvance', NULL, 'CARD_REQUESTED',
    '2026-12-17 10:00:00', @emp, 'SEED-1223 Z', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_z, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1224 ([SEED] Hyderabad partner meeting (company card)). Amount needed on card: INR 2000.0000',
    '2026-12-17 10:00:00', @emp, 'SEED-1223 Z', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_z, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-18 11:05:00', @mgr, 'SEED-1223 Z', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_z, 'CorporateCard', NULL, '[SEED] Pool card Z',
    '2026-12-19 09:00:00', @finance, 'SEED-1223 Z', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_z, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-21 for trip ADV-2026-2027-5EED1224 ([SEED] Hyderabad partner meeting (company card)), due back 2027-01-10',
    '2026-12-20 10:00:00', @finance, 'SEED-1223 Z', 'SEED');

COMMIT;

-- Check:
-- SELECT advance_number, title, status, request_type, expected_trip_start_date, expected_trip_end_date, settlement_due_date
-- FROM cash_advance WHERE notes LIKE 'SEED-1223 %';
-- SELECT c.nickname, a.assigned_from, a.assigned_to, a.expected_return_date, a.spend_limit
-- FROM corporate_card_assignment a JOIN corporate_card c ON c.card_id = a.card_id WHERE c.notes LIKE 'SEED-1223 %';
