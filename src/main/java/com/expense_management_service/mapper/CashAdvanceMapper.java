package com.expense_management_service.mapper;

import com.expense_management_service.dto.request.CashAdvanceRequest;
import com.expense_management_service.dto.response.AdvanceCompanyCardResponse;
import com.expense_management_service.dto.response.CashAdvanceResponse;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class CashAdvanceMapper {

    /** Optional so the mapper still works without Spring (unit tests): then no advance shows a company card. */
    private CorporateCardAssignmentRepository cardAssignments;

    @Autowired(required = false)
    public void setCardAssignments(CorporateCardAssignmentRepository cardAssignments) {
        this.cardAssignments = cardAssignments;
    }

    /** The expected trip dates are optional, but when both are given the end cannot be before the start. */
    static void assertExpectedTripDates(CashAdvanceRequest request) {
        LocalDate start = request.expectedTripStartDate();
        LocalDate end = request.expectedTripEndDate();
        if (start != null && end != null && end.isBefore(start)) {
            throw new IllegalArgumentException("Expected trip end date cannot be before the expected trip start date.");
        }
    }

    public CashAdvance toEntity(CashAdvanceRequest request) {
        assertExpectedTripDates(request);
        String purpose = request.purpose();
        if ((purpose == null || purpose.isBlank()) && request.title() != null && !request.title().isBlank()) {
            purpose = request.title();
            if (request.notes() != null && !request.notes().isBlank()) {
                purpose += " - " + request.notes();
            }
        } else if ((purpose == null || purpose.isBlank()) && request.notes() != null && !request.notes().isBlank()) {
            purpose = request.notes();
        }

        LocalDate dueDate = request.settlementDueDate() != null ? request.settlementDueDate() : request.neededByDate();

        return CashAdvance.builder()
                .advanceNumber(newAdvanceNumber(LocalDate.now()))
                .amount(request.amount())
                .baseAmount(request.baseAmount())
                .purpose(purpose)
                .title(request.title())
                .notes(request.notes())
                .neededByDate(request.neededByDate())
                .settlementDueDate(dueDate)
                .expectedTripStartDate(request.expectedTripStartDate())
                .expectedTripEndDate(request.expectedTripEndDate())
                .build();
    }

    public void updateEntity(CashAdvance entity, CashAdvanceRequest request) {
        assertExpectedTripDates(request);
        entity.setAmount(request.amount());
        entity.setBaseAmount(request.baseAmount());

        String purpose = request.purpose();
        if ((purpose == null || purpose.isBlank()) && request.title() != null && !request.title().isBlank()) {
            purpose = request.title();
            if (request.notes() != null && !request.notes().isBlank()) {
                purpose += " - " + request.notes();
            }
        } else if ((purpose == null || purpose.isBlank()) && request.notes() != null && !request.notes().isBlank()) {
            purpose = request.notes();
        }
        if (purpose != null && !purpose.isBlank()) {
            entity.setPurpose(purpose);
        }

        if (request.title() != null) {
            entity.setTitle(request.title());
        }
        if (request.notes() != null) {
            entity.setNotes(request.notes());
        }
        if (request.neededByDate() != null) {
            entity.setNeededByDate(request.neededByDate());
        }
        if (request.expectedTripStartDate() != null) {
            entity.setExpectedTripStartDate(request.expectedTripStartDate());
        }
        if (request.expectedTripEndDate() != null) {
            entity.setExpectedTripEndDate(request.expectedTripEndDate());
        }

        LocalDate dueDate = request.settlementDueDate() != null ? request.settlementDueDate() : request.neededByDate();
        if (dueDate != null) {
            entity.setSettlementDueDate(dueDate);
        }
    }

    public CashAdvanceResponse toResponse(CashAdvance entity) {
        List<CorporateCardAssignment> cards = cardAssignments == null || entity.getAdvanceId() == null
                ? List.of()
                : cardAssignments.findByTripCashAdvanceIdOrderByAssignedFromDescAssignedAtDesc(entity.getAdvanceId());
        return toResponse(entity, companyCardOf(cards));
    }

    /** A list of advances, with the company cards of all of them read in one query. */
    public List<CashAdvanceResponse> toResponses(Collection<CashAdvance> entities) {
        Map<UUID, List<CorporateCardAssignment>> cardsByAdvance = new HashMap<>();
        List<UUID> ids = entities.stream().map(CashAdvance::getAdvanceId).filter(Objects::nonNull).toList();
        if (cardAssignments != null && !ids.isEmpty()) {
            for (CorporateCardAssignment a : cardAssignments.findByTripCashAdvanceIdIn(ids)) {
                cardsByAdvance.computeIfAbsent(a.getTripCashAdvanceId(), k -> new java.util.ArrayList<>()).add(a);
            }
        }
        return entities.stream()
                .map(e -> toResponse(e, companyCardOf(cardsByAdvance.getOrDefault(e.getAdvanceId(), List.of()))))
                .toList();
    }

    /** The card given for the advance: the one still held wins, else the latest given. Null when none was given. */
    static AdvanceCompanyCardResponse companyCardOf(List<CorporateCardAssignment> assignments) {
        CorporateCardAssignment pick = assignments.stream()
                .max(Comparator.<CorporateCardAssignment, Boolean>comparing(a -> a.getAssignedTo() == null)
                        .thenComparing(CorporateCardAssignment::getAssignedFrom, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(CorporateCardAssignment::getAssignedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(null);
        if (pick == null) {
            return null;
        }
        CorporateCard card = pick.getCard();
        return new AdvanceCompanyCardResponse(
                pick.getAssignmentId(),
                card != null ? card.getCardId() : null,
                card != null ? card.displayLabel() : null,
                card != null ? card.maskedNumber() : null,
                pick.getSpendLimit(),
                card != null && card.getCurrency() != null ? card.getCurrency().getCurrencyCode() : null,
                pick.getAssignedFrom(),
                pick.getAssignedTo(),
                pick.getAssignedTo() == null);
    }

    private CashAdvanceResponse toResponse(CashAdvance entity, AdvanceCompanyCardResponse companyCard) {
        // Rows created before neededByDate was stored have it null; fall back to the due date for them.
        LocalDate neededBy = entity.getNeededByDate() != null
                ? entity.getNeededByDate()
                : entity.getSettlementDueDate();

        return new CashAdvanceResponse(
                entity.getAdvanceId(),
                entity.getEmployeeId(),
                entity.getManagerId(),
                entity.getCostCenter() != null ? entity.getCostCenter().getCostCenterId() : null,
                entity.getCostCenter() != null ? entity.getCostCenter().getCostCenterName() : null,
                entity.getAmount(),
                entity.getCurrency() != null ? entity.getCurrency().getCurrencyId() : null,
                entity.getCurrency() != null ? entity.getCurrency().getCurrencyCode() : null,
                entity.getBaseAmount(),
                entity.getPurpose(),
                entity.getStatus(),
                entity.getSettlementDueDate(),
                neededBy,
                entity.getOutstandingBalance(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getTitle(),
                entity.getNotes(),
                entity.getCarriedInAmount(),
                entity.getCarriedOutAmount(),
                entity.getExpectedTripStartDate(),
                entity.getExpectedTripEndDate(),
                entity.getApprovedAmount(),
                entity.getDisbursedAmount(),
                "REJECTED".equalsIgnoreCase(entity.getStatus()) ? entity.getRejectionReason() : null,
                "DEFERRED".equalsIgnoreCase(entity.getStatus()) ? entity.getDeferredReason() : null,
                entity.getRequestType() == null ? "COMPLETE_NEW" : entity.getRequestType(),
                entity.getAdditionalAmountRequested(),
                entity.getTotalAdvanceAllocation(),
                entity.getEmployeeJustification(),
                entity.getAdvanceNumber(),
                // requestedAmount is stored on the first manager decision; before that the amount is what was requested.
                entity.getRequestedAmount() != null ? entity.getRequestedAmount() : entity.getAmount(),
                entity.getRecommendedTreatment(),
                entity.getCarryForwardReadyAmount(),
                entity.getRecommendedSetOffAmount(),
                companyCard
        );
    }

    /**
     * Reference in the same form as an expense report number: ADV-&lt;fiscal year&gt;-&lt;8 hex characters&gt;. The fiscal year
     * runs April to March, the same convention as the expense report numbers.
     */
    public static String newAdvanceNumber(LocalDate date) {
        int startYear = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return "ADV-" + startYear + "-" + (startYear + 1) + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }
}
