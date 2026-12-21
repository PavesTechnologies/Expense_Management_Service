-- DEV ONLY. Gives the old Pune trip (ADV-2026-2027-5EED1210, 16-20 Nov 2026, seeded by past-trip-company-card.sql) its
-- own company card again. Its card P was later moved to ADV-2026-2027-14FEEDF3 (visit to hyderabad), which left the
-- trip's report EXP-2026-2027-A1B8947A with no usable card. Card P is left as it is.
--   * New SHARED_POOL card [SEED] Pool card V (7707), held by Sindhu from 16 Nov, linked to the trip, not returned,
--     due back 30 Dec 2026 (before the trip's settlement date, 8 Jan 2027). Spend limit 25000.
-- Rollback: pune-onsite-card-v-rollback.sql.

SET @emp      = '5100014';
SET @finance  = '5100031';
SET @currency = UNHEX('957eac81b81d4d2c8d936bb3c979dbf4'); -- INR
SET @gl       = (SELECT gl_account_id FROM corporate_card WHERE nickname = 'ttk');
SET @adv_p    = UNHEX('2f0f51a8df534408b177732513358f91'); -- ADV-2026-2027-5EED1210
SET @card_v   = UNHEX('22f706724ffb43cd801256301a4ebeac');
SET @asg_v    = UNHEX('ec18509e6bf340649c7a908d9e943ad3');

START TRANSACTION;

INSERT INTO corporate_card (card_id, card_type, created_at, created_by, credit_limit, issuing_bank, last_four, network,
    nickname, notes, status, status_reason, updated_at, currency_id, gl_account_id)
VALUES (@card_v, 'SHARED_POOL', '2026-11-10 09:00:00', @finance, 200000.0000, 'IndusInd Bank', '7707', 'VISA',
    '[SEED] Pool card V', 'SEED-1218 V', 'ACTIVE', NULL, '2026-11-10 09:00:00', @currency, @gl);

INSERT INTO corporate_card_assignment (assignment_id, card_id, employee_id, assigned_from, assigned_to, assigned_by,
    assigned_at, notes, trip_cash_advance_id, trip_report_id, expected_return_date, spend_limit)
VALUES (@asg_v, @card_v, @emp, '2026-11-16', NULL, @finance, '2026-11-14 10:00:00',
    'Card request: ADV-2026-2027-5EED1210 ([SEED] Pune client onsite (company card))', @adv_p, NULL, '2026-12-30', 25000.0000);

INSERT INTO audit_log (audit_id, action, entity_id, entity_name, old_value, new_value, performed_at, performed_by, reason, source)
VALUES
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_CREATED', @card_v, 'CorporateCard', NULL, '[SEED] Pool card V', '2026-11-10 09:00:00', @finance, 'SEED-1218 V', 'SEED'),
(UNHEX(REPLACE(UUID(), '-', '')), 'CORPORATE_CARD_ASSIGNED', @card_v, 'CorporateCard', NULL,
    'Sindhu Yanala (5100014) from 2026-11-16 for trip ADV-2026-2027-5EED1210 ([SEED] Pune client onsite (company card)), due back 2026-12-30',
    '2026-11-14 10:00:00', @finance, 'SEED-1218 V', 'SEED');

COMMIT;
