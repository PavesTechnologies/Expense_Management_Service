-- DEV ONLY. Removes what past-trip-company-card.sql seeded. Delete any expense reports/lines you created on these
-- trips first (lines charged to the seed cards reference corporate_card).
START TRANSACTION;
DELETE FROM audit_log WHERE reason IN ('SEED-1210 P', 'SEED-1210 Q') AND source = 'SEED';
DELETE FROM audit_log WHERE entity_id IN (UNHEX('7c1b5613c5d848fc98dcea32aecb1ab6'), UNHEX('e9d61c33eaf74b41a6baa6b35de98601'));
DELETE FROM corporate_card_assignment WHERE card_id IN (UNHEX('7c1b5613c5d848fc98dcea32aecb1ab6'), UNHEX('e9d61c33eaf74b41a6baa6b35de98601'));
DELETE FROM corporate_card WHERE card_id IN (UNHEX('7c1b5613c5d848fc98dcea32aecb1ab6'), UNHEX('e9d61c33eaf74b41a6baa6b35de98601'));
DELETE FROM cash_advance WHERE advance_id IN (UNHEX('2f0f51a8df534408b177732513358f91'), UNHEX('7580740a2b3e46c186be127d1442f1c2'));
COMMIT;
