-- DEV ONLY. Removes exactly the advance seeded by dec-trip-cash-advance.sql and its audit rows (matched by fixed id).
-- Remove any expense report linked to it first.

DELETE FROM audit_log WHERE entity_id = UNHEX('42aeb7fb74563e1b9748e85dae85c5d4') AND source = 'SEED';
DELETE FROM cash_advance WHERE advance_id = UNHEX('42aeb7fb74563e1b9748e85dae85c5d4');
