-- DEV ONLY. Removes what pune-onsite-card-v.sql seeded. Delete or re-pay any expense lines charged to card V first.
START TRANSACTION;
DELETE FROM audit_log WHERE entity_id = UNHEX('22f706724ffb43cd801256301a4ebeac');
DELETE FROM corporate_card_assignment WHERE card_id = UNHEX('22f706724ffb43cd801256301a4ebeac');
DELETE FROM corporate_card WHERE card_id = UNHEX('22f706724ffb43cd801256301a4ebeac');
COMMIT;
