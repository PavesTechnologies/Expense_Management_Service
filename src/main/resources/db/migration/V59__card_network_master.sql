-- V59: Card network master (Masters > Card Configuration > Networks), replacing the CardNetwork Java enum.
--
-- corporate_card.network and corporate_card_profile.network keep the same values (VISA, MASTERCARD, RUPAY, AMEX,
-- DINERS, OTHER) but become plain VARCHAR(20) so new networks from the master can be stored. ddl-auto=update does
-- NOT change an existing column's type, so the two ALTERs below must be run once by hand; the CREATE TABLE is done by
-- ddl-auto (Flyway is disabled for this service; this file records the change). CardNetworkSeeder fills the default
-- networks on start-up while the table is empty.
-- No data changes: every existing value stays as it is.
-- Rollback (only while every value is still one of the six old codes):
--   ALTER TABLE corporate_card MODIFY network ENUM('AMEX','DINERS','MASTERCARD','OTHER','RUPAY','VISA') NOT NULL;
--   ALTER TABLE corporate_card_profile MODIFY network ENUM('AMEX','DINERS','MASTERCARD','OTHER','RUPAY','VISA') NOT NULL;
--   DROP TABLE card_network;

ALTER TABLE corporate_card MODIFY network VARCHAR(20) NOT NULL;
ALTER TABLE corporate_card_profile MODIFY network VARCHAR(20) NOT NULL;

CREATE TABLE card_network (
    network_id   BINARY(16)   NOT NULL PRIMARY KEY,
    network_code VARCHAR(20)  NOT NULL,
    network_name VARCHAR(100) NOT NULL,
    active       BIT          NOT NULL DEFAULT 1,
    created_by   VARCHAR(255) NULL,
    created_at   DATETIME(6)  NULL,
    updated_at   DATETIME(6)  NULL,
    CONSTRAINT uk_card_network_code UNIQUE (network_code),
    CONSTRAINT uk_card_network_name UNIQUE (network_name)
);
