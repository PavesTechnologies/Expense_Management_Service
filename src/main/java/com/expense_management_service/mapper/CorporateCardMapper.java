package com.expense_management_service.mapper;

import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import org.springframework.stereotype.Component;

@Component
public class CorporateCardMapper {

    /** Copies the editable fields; the GL account and currency are resolved and set by the service. */
    public void applyRequest(CorporateCard entity, CorporateCardRequest request) {
        entity.setNickname(request.nickname().trim());
        entity.setLastFour(request.lastFour().trim());
        entity.setNetwork(request.network());
        entity.setIssuingBank(request.issuingBank().trim());
        entity.setCardType(request.cardType());
        entity.setCreditLimit(request.creditLimit());
        entity.setNotes(trimToNull(request.notes()));
    }

    public CorporateCardResponse toResponse(CorporateCard card, CorporateCardAssignment current, String holderName) {
        var gl = card.getGlAccount();
        var currency = card.getCurrency();
        return new CorporateCardResponse(
                card.getCardId(),
                card.getNickname(),
                card.getLastFour(),
                card.maskedNumber(),
                card.getNetwork() != null ? card.getNetwork().name() : null,
                card.getIssuingBank(),
                card.getCardType() != null ? card.getCardType().name() : null,
                gl != null ? gl.getGlAccountId() : null,
                gl != null ? gl.getGlAccountCode() : null,
                gl != null ? gl.getGlAccountName() : null,
                currency != null ? currency.getCurrencyId() : null,
                currency != null ? currency.getCurrencyCode() : null,
                card.getCreditLimit(),
                card.getStatus() != null ? card.getStatus().name() : null,
                card.getStatusReason(),
                card.getNotes(),
                card.displayLabel(),
                current == null ? null : new CorporateCardResponse.Holder(current.getAssignmentId(),
                        current.getEmployeeId(), holderName, current.getAssignedFrom()),
                card.getCreatedBy(),
                card.getCreatedAt(),
                card.getUpdatedAt());
    }

    public CorporateCardAssignmentResponse toAssignmentResponse(CorporateCardAssignment a, String employeeName) {
        return new CorporateCardAssignmentResponse(
                a.getAssignmentId(),
                a.getCard().getCardId(),
                a.getCard().displayLabel(),
                a.getEmployeeId(),
                employeeName,
                a.getAssignedFrom(),
                a.getAssignedTo(),
                a.isCurrent(),
                a.getAssignedBy(),
                a.getAssignedAt(),
                a.getNotes(),
                a.getUnassignedBy(),
                a.getUnassignedAt(),
                a.getUnassignReason());
    }

    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable) {
        CorporateCard card = a.getCard();
        return new EmployeeCorporateCardResponse(
                card.getCardId(),
                a.getAssignmentId(),
                card.getNickname(),
                card.maskedNumber(),
                card.getNetwork() != null ? card.getNetwork().name() : null,
                card.getIssuingBank(),
                card.getCardType() != null ? card.getCardType().name() : null,
                card.getStatus() != null ? card.getStatus().name() : null,
                card.displayLabel(),
                a.getAssignedFrom(),
                a.getAssignedTo(),
                a.isCurrent(),
                selectable);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
