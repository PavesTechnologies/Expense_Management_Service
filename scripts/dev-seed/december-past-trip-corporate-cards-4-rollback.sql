-- DEV ONLY. Removes what december-past-trip-corporate-cards-4.sql seeded. Delete any expense reports/lines you created
-- on these trips first (lines charged to the seed cards reference corporate_card).
START TRANSACTION;
DELETE FROM audit_log WHERE reason IN ('SEED-1223 Y', 'SEED-1223 Z') AND source = 'SEED';
DELETE FROM audit_log WHERE entity_id IN (UNHEX('a52cebda47c442cca7987b5b9dbc1340'), UNHEX('2f073572c64646bf8e8e06aa7ea2111e'));
DELETE FROM corporate_card_assignment WHERE card_id IN (UNHEX('a52cebda47c442cca7987b5b9dbc1340'), UNHEX('2f073572c64646bf8e8e06aa7ea2111e'));
DELETE FROM corporate_card WHERE card_id IN (UNHEX('a52cebda47c442cca7987b5b9dbc1340'), UNHEX('2f073572c64646bf8e8e06aa7ea2111e'));
DELETE FROM cash_advance WHERE advance_id IN (UNHEX('b5dde5ed1046462095b1750406aedf07'), UNHEX('da90746f8673412b874d4c3b036ca6aa'));
COMMIT;
