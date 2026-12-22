-- DEV ONLY. Seeds two past company-card trips for Sindhu Yanala (5100014) on 2026-12-21, as card requests made from
-- Cash Advance -> Corporate Cards (a cash advance of type CORPORATE_CARD: no cash paid, nothing outstanding), so
-- company-card line items can be added and the report taken through approvals. Do not run against production.
--
--   * W: Bengaluru vendor audit 7-9 Dec 2026, settle by 8 Jan 2027.  Card W, limit INR 2000, due back 2 Jan 2027.
--     X: Chennai customer workshop 18-20 Dec 2026, settle by 19 Jan 2027.  Card X, limit INR 2000, due back 5 Jan 2027.
--   * Approvals, as the app writes them: employee requests -> reporting manager (Rama Durgam) approves -> Finance
--     (Jagadish) creates a SHARED_POOL card and assigns it to the trip. Advance status CARD_ISSUED.
--   * Cards are held from the trip start, linked to the card advance, NOT returned yet. Dates respect the app rules:
--     settlement within 30 days of the trip end; card due back after the trip end, within 30 days, and not after the
--     settlement date.
--   * Cards and card requests bill the Engineering cost center.
--   * Fresh cards because Sindhu's other cards overlap these dates. Cost center budget is NOT charged.
-- Rollback: december-past-trip-corporate-cards-3-rollback.sql.

SET @emp      = '5100014';
SET @mgr      = '5100023'; -- Rama Durgam (reporting manager)
SET @finance  = '5100031'; -- Jagadish Reddy Pannala (Finance)
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @cc       = UNHEX('071e031ba9e84b7ab23ed53b7bdea90e'); -- Engineering (Eng)
SET @gl       = (SELECT gl_account_id FROM gl_account WHERE gl_account_code = '100001'); -- Travel Expenses (legacy NOT NULL column)

SET @adv_w  = UNHEX('0f88f432d0a64e4dbabae51cdc6d4c30');
SET @adv_x  = UNHEX('5d09c095e75a43bb96c594cea0382004');
SET @card_w = UNHEX('414dc65ff16b481cb85977e83233d601');
SET @card_x = UNHEX('9632c43b4812412e9af69386de32232e');
SET @asg_w  = UNHEX('c0d02d3fea7c4c85861f5e727be9b19c');
SET @asg_x  = UNHEX('a359b4d5243c405bbaa57552e3d83522');

START TRANSACTION;

-- The card requests: cash advances of type CORPORATE_CARD, as CorporateCardTripRequestServiceImpl creates them.
INSERT INTO cash_advance (advance_id, version, advance_number, employee_id, manager_id, title, purpose, notes,
    amount, requested_amount, base_amount, outstanding_balance, carried_in_amount, carried_out_amount,
    currency_id, cost_center_id, status, request_type, needed_by_date, settlement_due_date,
    expected_trip_start_date, expected_trip_end_date, expense_deadline_reopened, created_at, updated_at)
VALUES
(@adv_w, 0, 'ADV-2026-2027-5EED1221', @emp, @mgr,
    '[SEED] Bengaluru vendor audit (company card)', 'Vendor audit - flights, hotel and local travel on company card', 'SEED-1221 W',
    2000.0000, 2000.0000, 2000.0000, 0.0000, 0.0000, 0.0000,
    @currency, @cc, 'CARD_ISSUED', 'CORPORATE_CARD', '2026-12-06', '2027-01-08',
    '2026-12-07', '2026-12-09', b'0', '2026-12-01 10:00:00', '2026-12-05 10:00:00'),
(@adv_x, 0, 'ADV-2026-2027-5EED1222', @emp, @mgr,
    '[SEED] Chennai customer workshop (company card)', 'Customer workshop - flights, hotel and meals on company card', 'SEED-1221 X',
    2000.0000, 2000.0000, 2000.0000, 0.0000, 0.0000, 0.0000,
    @currency, @cc, 'CARD_ISSUED', 'CORPORATE_CARD', '2026-12-17', '2027-01-19',
    '2026-12-18', '2026-12-20', b'0', '2026-12-13 10:00:00', '2026-12-17 10:00:00');

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id, cost_center_id)
VALUES
(@card_w, 'SHARED_POOL', '2026-12-04 09:00:00', @finance, 200000.0000, 'Federal Bank', '7708', 'MASTERCARD',
    '[SEED] Pool card W', 'SEED-1221 W', 'ACTIVE', NULL, '2026-12-04 09:00:00', @currency, @gl, @cc),
(@card_x, 'SHARED_POOL', '2026-12-16 09:00:00', @finance, 200000.0000, 'IDFC First Bank', '7709', 'VISA',
    '[SEED] Pool card X', 'SEED-1221 X', 'ACTIVE', NULL, '2026-12-16 09:00:00', @currency, @gl, @cc);

-- Held from the trip start, linked to the card advance, not returned (assigned_to NULL), due back in the future.
INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date, spend_limit)
VALUES
(@asg_w, @card_w, @emp, '2026-12-07', NULL, @finance, '2026-12-05 10:00:00',
    'Card request: ADV-2026-2027-5EED1221 ([SEED] Bengaluru vendor audit (company card))', @adv_w, NULL, '2027-01-02', 2000.0000),
(@asg_x, @card_x, @emp, '2026-12-18', NULL, @finance, '2026-12-17 10:00:00',
    'Card request: ADV-2026-2027-5EED1222 ([SEED] Chennai customer workshop (company card))', @adv_x, NULL, '2027-01-05', 2000.0000);

-- Approval trail: advance created (CARD_REQUESTED), card requested, manager approved, card created and assigned.
INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
-- W
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_CREATED', @adv_w, 'CashAdvance', NULL, 'CARD_REQUESTED',
    '2026-12-01 10:00:00', @emp, 'SEED-1221 W', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_w, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1221 ([SEED] Bengaluru vendor audit (company card)). Amount needed on card: INR 2000.0000',
    '2026-12-01 10:00:00', @emp, 'SEED-1221 W', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_w, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-02 11:05:00', @mgr, 'SEED-1221 W', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_w, 'CorporateCard', NULL, '[SEED] Pool card W',
    '2026-12-04 09:00:00', @finance, 'SEED-1221 W', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_w, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-07 for trip ADV-2026-2027-5EED1221 ([SEED] Bengaluru vendor audit (company card)), due back 2027-01-02',
    '2026-12-05 10:00:00', @finance, 'SEED-1221 W', 'SEED'),
-- X
(UNHEX(REPLACE(UUID(), '-', '')), 'CASH_ADVANCE_CREATED', @adv_x, 'CashAdvance', NULL, 'CARD_REQUESTED',
    '2026-12-13 10:00:00', @emp, 'SEED-1221 X', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_REQUESTED', @adv_x, 'CorporateCardRequest', NULL,
    'Sindhu Yanala (5100014) asked for a company card for trip ADV-2026-2027-5EED1222 ([SEED] Chennai customer workshop (company card)). Amount needed on card: INR 2000.0000',
    '2026-12-13 10:00:00', @emp, 'SEED-1221 X', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_MANAGER_APPROVED', @adv_x, 'CorporateCardRequest', NULL,
    'Approved by reporting manager Rama  Durgam (5100023)', '2026-12-14 11:05:00', @mgr, 'SEED-1221 X', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_x, 'CorporateCard', NULL, '[SEED] Pool card X',
    '2026-12-16 09:00:00', @finance, 'SEED-1221 X', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_x, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-12-18 for trip ADV-2026-2027-5EED1222 ([SEED] Chennai customer workshop (company card)), due back 2027-01-05',
    '2026-12-17 10:00:00', @finance, 'SEED-1221 X', 'SEED');

COMMIT;

-- Check:
-- SELECT advance_number, title, status, request_type, expected_trip_start_date, expected_trip_end_date, settlement_due_date
-- FROM cash_advance WHERE notes LIKE 'SEED-1221 %';
-- SELECT c.nickname, a.assigned_from, a.assigned_to, a.expected_return_date, a.spend_limit
-- FROM corporate_card_assignment a JOIN corporate_card c ON c.card_id = a.card_id WHERE c.notes LIKE 'SEED-1221 %';
