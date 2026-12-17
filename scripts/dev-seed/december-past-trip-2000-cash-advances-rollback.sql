-- DEV ONLY. Removes exactly the two advances created by december-past-trip-2000-cash-advances.sql and their
-- audit rows. Delete any expense reports / adjustments created against these advances first.

START TRANSACTION;

DELETE FROM audit_log
WHERE entity_name = 'CashAdvance'
  AND reason IN ('SEED-1216-2K A', 'SEED-1216-2K B');

DELETE FROM cash_advance
WHERE advance_id IN (
    UNHEX('9106b663578d4acbaba3624e98fd9316'),
    UNHEX('91c1ec09b4714bafb4eff240f4e40b11'));

COMMIT;
