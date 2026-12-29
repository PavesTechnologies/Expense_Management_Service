-- DEV ONLY. Removes exactly the advance created by past-trip-2000-cash-advance.sql and its audit rows.
-- Delete any expense reports / adjustments created against this advance first.

START TRANSACTION;

DELETE FROM audit_log
WHERE entity_name = 'CashAdvance'
  AND reason = 'SEED-1201 P';

DELETE FROM cash_advance
WHERE advance_id = UNHEX('b72b59af32da456997ee3e3b31e54dd3');

COMMIT;
