-- V53: Link a corporate card assignment to the trip it was given for, and record when it is due back.
--
-- A trip is either the employee's expense report (trip dates on the report) or their cash advance (expected trip
-- dates). At most one of the two is set; both null means the card was handed over without naming a trip.
-- When a trip is set, CorporateCardServiceImpl only lets the card be charged on that trip's expense report.
-- No foreign keys: a draft report can still be deleted; the assignment then simply shows the trip as removed.
--
-- Everything here is additive: three new nullable columns. No existing data is changed.
-- Rollback: ALTER TABLE corporate_card_assignment DROP INDEX idx_card_assignment_trip_report,
--           DROP INDEX idx_card_assignment_trip_advance, DROP COLUMN trip_report_id,
--           DROP COLUMN trip_cash_advance_id, DROP COLUMN expected_return_date;

ALTER TABLE corporate_card_assignment
    ADD COLUMN trip_report_id       BINARY(16) NULL,
    ADD COLUMN trip_cash_advance_id BINARY(16) NULL,
    ADD COLUMN expected_return_date DATE       NULL,
    ADD INDEX idx_card_assignment_trip_report (trip_report_id),
    ADD INDEX idx_card_assignment_trip_advance (trip_cash_advance_id);
