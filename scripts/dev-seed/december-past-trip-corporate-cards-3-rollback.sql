-- DEV ONLY. Removes what december-past-trip-corporate-cards-3.sql seeded. Delete any expense reports/lines you created
-- on these trips first (lines charged to the seed cards reference corporate_card).
START TRANSACTION;
DELETE FROM audit_log WHERE reason IN ('SEED-1221 W', 'SEED-1221 X') AND source = 'SEED';
DELETE FROM audit_log WHERE entity_id IN (UNHEX('414dc65ff16b481cb85977e83233d601'), UNHEX('9632c43b4812412e9af69386de32232e'));
DELETE FROM corporate_card_assignment WHERE card_id IN (UNHEX('414dc65ff16b481cb85977e83233d601'), UNHEX('9632c43b4812412e9af69386de32232e'));
DELETE FROM corporate_card WHERE card_id IN (UNHEX('414dc65ff16b481cb85977e83233d601'), UNHEX('9632c43b4812412e9af69386de32232e'));
DELETE FROM cash_advance WHERE advance_id IN (UNHEX('0f88f432d0a64e4dbabae51cdc6d4c30'), UNHEX('5d09c095e75a43bb96c594cea0382004'));
COMMIT;
