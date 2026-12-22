-- DEV ONLY. Removes what december-past-trip-corporate-cards-2.sql seeded. Delete any expense reports/lines you created
-- on these trips first (lines charged to the seed cards reference corporate_card).
START TRANSACTION;
DELETE FROM audit_log WHERE reason IN ('SEED-1218 T', 'SEED-1218 U') AND source = 'SEED';
DELETE FROM audit_log WHERE entity_id IN (UNHEX('8b118532a0b14a1eb3fa6ab3f3dc7f05'), UNHEX('9bf1c1f182c54c0c8121e577fba189b5'));
DELETE FROM corporate_card_assignment WHERE card_id IN (UNHEX('8b118532a0b14a1eb3fa6ab3f3dc7f05'), UNHEX('9bf1c1f182c54c0c8121e577fba189b5'));
DELETE FROM corporate_card WHERE card_id IN (UNHEX('8b118532a0b14a1eb3fa6ab3f3dc7f05'), UNHEX('9bf1c1f182c54c0c8121e577fba189b5'));
DELETE FROM cash_advance WHERE advance_id IN (UNHEX('9e31d243400f4ede8398432dcdb8cfed'), UNHEX('e7cb778aa5b3497d8df32632a34258ae'));
COMMIT;
