package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** A corporate card as Admin/Finance (and a manager, for their team) see it. Never carries more than the last 4 digits. */
public record CorporateCardResponse(
        UUID cardId,
        String nickname,
        String lastFour,
        /** "•••• 4321" */
        String maskedNumber,
        String network,
        String issuingBank,
        String cardType,
        UUID currencyId,
        String currencyCode,
        BigDecimal creditLimit,
        String status,
        String statusReason,
        String notes,
        /** "HDFC Bank VISA •••• 4321 (Travel Pool Card 2)" */
        String displayLabel,
        /** Who holds the card now; null when it is with Finance. */
        Holder currentHolder,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        /** What has been charged on the card (expense lines that name it); null when not computed. */
        Spend spend,
        /**
         * Where the card's spend is charged: source HOME (named card, the holder's home cost center; no id here),
         * CARD (pooled card with its own cost center) or TRIP (pooled card without one: the trip's cost center).
         */
        CardCostCenterResponse costCenter,
        /** The card configuration (Masters) the card was onboarded from; null when none. */
        ProfileRef cardProfile
) {
    /** A card configuration, by id and name. */
    public record ProfileRef(UUID profileId, String name) {
    }

    /** The form without a card configuration. */
    public CorporateCardResponse(UUID cardId, String nickname, String lastFour, String maskedNumber, String network,
                                 String issuingBank, String cardType, UUID currencyId, String currencyCode,
                                 BigDecimal creditLimit, String status, String statusReason, String notes,
                                 String displayLabel, Holder currentHolder, String createdBy, LocalDateTime createdAt,
                                 LocalDateTime updatedAt, Spend spend, CardCostCenterResponse costCenter) {
        this(cardId, nickname, lastFour, maskedNumber, network, issuingBank, cardType, currencyId, currencyCode,
                creditLimit, status, statusReason, notes, displayLabel, currentHolder, createdBy, createdAt, updatedAt,
                spend, costCenter, null);
    }

    /** The form without a cost center. */
    public CorporateCardResponse(UUID cardId, String nickname, String lastFour, String maskedNumber, String network,
                                 String issuingBank, String cardType, UUID currencyId, String currencyCode,
                                 BigDecimal creditLimit, String status, String statusReason, String notes,
                                 String displayLabel, Holder currentHolder, String createdBy, LocalDateTime createdAt,
                                 LocalDateTime updatedAt, Spend spend) {
        this(cardId, nickname, lastFour, maskedNumber, network, issuingBank, cardType, currencyId, currencyCode,
                creditLimit, status, statusReason, notes, displayLabel, currentHolder, createdBy, createdAt, updatedAt,
                spend, null);
    }

    public CorporateCardResponse(UUID cardId, String nickname, String lastFour, String maskedNumber, String network,
                                 String issuingBank, String cardType, UUID currencyId, String currencyCode,
                                 BigDecimal creditLimit, String status, String statusReason, String notes,
                                 String displayLabel, Holder currentHolder, String createdBy, LocalDateTime createdAt,
                                 LocalDateTime updatedAt) {
        this(cardId, nickname, lastFour, maskedNumber, network, issuingBank, cardType, currencyId, currencyCode,
                creditLimit, status, statusReason, notes, displayLabel, currentHolder, createdBy, createdAt, updatedAt,
                null, null);
    }

    /** This card with its holder replaced (e.g. to add the planned trip). */
    public CorporateCardResponse withHolder(Holder holder) {
        return new CorporateCardResponse(cardId, nickname, lastFour, maskedNumber, network, issuingBank, cardType,
                currencyId, currencyCode, creditLimit, status, statusReason, notes, displayLabel, holder, createdBy,
                createdAt, updatedAt, spend, costCenter, cardProfile);
    }

    /**
     * Card spend in the organization base currency ({@code currencyCode}): base amount of each line, else its amount.
     * {@code total}/{@code lineCount} cover every expense ever charged on the card; {@code holderTotal}/
     * {@code holderLineCount} only those charged by the current holder while they hold it (zero when nobody does).
     */
    public record Spend(BigDecimal total, long lineCount, BigDecimal holderTotal, long holderLineCount,
                        String currencyCode) {
    }

    /**
     * The current holder. {@code trip} is the trip the card was given for (null when none was named);
     * {@code overdue} is true once the expected return date has passed. {@code handBackReportedAt} is when the holder
     * said they handed the card back (Finance still confirms by unassigning); null when they have not.
     * {@code spendLimit} is the most that may be charged during this holding (base currency, compare with
     * {@link Spend#holderTotal()}); null when no limit was set. {@code plannedTrip}: when {@code trip} is null, the
     * upcoming-trip request the card was issued for (type {@code UPCOMING_TRIP}; such a trip has no report or advance
     * to link), so the trip still shows; null otherwise.
     */
    public record Holder(UUID assignmentId, String employeeId, String employeeName, LocalDate assignedFrom,
                         CorporateCardTripResponse trip, LocalDate expectedReturnDate, boolean overdue,
                         java.time.LocalDateTime handBackReportedAt, BigDecimal spendLimit,
                         CorporateCardTripResponse plannedTrip) {
        public Holder(UUID assignmentId, String employeeId, String employeeName, LocalDate assignedFrom,
                      CorporateCardTripResponse trip, LocalDate expectedReturnDate, boolean overdue,
                      java.time.LocalDateTime handBackReportedAt, BigDecimal spendLimit) {
            this(assignmentId, employeeId, employeeName, assignedFrom, trip, expectedReturnDate, overdue,
                    handBackReportedAt, spendLimit, null);
        }

        public Holder withPlannedTrip(CorporateCardTripResponse planned) {
            return new Holder(assignmentId, employeeId, employeeName, assignedFrom, trip, expectedReturnDate, overdue,
                    handBackReportedAt, spendLimit, planned);
        }

        public Holder(UUID assignmentId, String employeeId, String employeeName, LocalDate assignedFrom) {
            this(assignmentId, employeeId, employeeName, assignedFrom, null, null, false, null, null);
        }

        /** The form without a spending limit. */
        public Holder(UUID assignmentId, String employeeId, String employeeName, LocalDate assignedFrom,
                      CorporateCardTripResponse trip, LocalDate expectedReturnDate, boolean overdue,
                      java.time.LocalDateTime handBackReportedAt) {
            this(assignmentId, employeeId, employeeName, assignedFrom, trip, expectedReturnDate, overdue,
                    handBackReportedAt, null);
        }
    }
}
