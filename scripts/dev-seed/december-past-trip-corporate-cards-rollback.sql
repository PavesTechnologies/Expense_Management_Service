-- DEV ONLY. Removes what december-past-trip-corporate-cards.sql seeded. Delete any expense reports/lines you created
-- on these trips first (lines charged to the seed cards reference corporate_card).
START TRANSACTION;
DELETE FROM audit_log WHERE reason IN ('SEED-1217 R', 'SEED-1217 S') AND source = 'SEED';
DELETE FROM audit_log WHERE entity_id IN (UNHEX('5a0bd3716fef45a3b422f03fe74c2e32'), UNHEX('8f8eaea87ca34c7a9125a37075ff460e'));
DELETE FROM corporate_card_assignment WHERE card_id IN (UNHEX('5a0bd3716fef45a3b422f03fe74c2e32'), UNHEX('8f8eaea87ca34c7a9125a37075ff460e'));
DELETE FROM corporate_card WHERE card_id IN (UNHEX('5a0bd3716fef45a3b422f03fe74c2e32'), UNHEX('8f8eaea87ca34c7a9125a37075ff460e'));
DELETE FROM cash_advance WHERE advance_id IN (UNHEX('86ba4cbcca724ca9b48e460bb2a991f2'), UNHEX('802f2b5c21dc4a30aa13542bb9cf2f83'));
COMMIT;
