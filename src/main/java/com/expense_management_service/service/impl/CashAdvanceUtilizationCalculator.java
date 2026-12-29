package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse.CategoryUtilization;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse.LineUtilization;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse.LinkedReport;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse.ReceiptLink;
import com.expense_management_service.entity.ApprovalLineItemReview;
import com.expense_management_service.entity.BudgetEncumbrance;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.CashAdvanceRepayment;
import com.expense_management_service.entity.ExpenseCategory;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.Receipt;
import com.expense_management_service.enums.BudgetEncumbranceStatus;
import com.expense_management_service.enums.LineItemReviewStatus;
import com.expense_management_service.repository.ApprovalLineItemReviewRepository;
import com.expense_management_service.repository.BudgetEncumbranceRepository;
import com.expense_management_service.repository.CashAdvanceAdjustmentRepository;
import com.expense_management_service.repository.CashAdvanceRepaymentRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.ReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The single place that turns a cash advance's linked reports into utilization figures. Settlement and
 * approval screens display this output; no caller should re-derive these numbers.
 * <p>
 * Callers are responsible for the access check. This class only calculates.
 */
@Component
@RequiredArgsConstructor
public class CashAdvanceUtilizationCalculator {

    private static final String CLOSED = "CLOSED";
    private static final String UNCATEGORIZED = "UNCATEGORIZED";

    private static final String VERIFIED_APPROVED = "APPROVED";
    private static final String VERIFIED_RETURNED = "RETURNED";
    private static final String VERIFIED_PENDING = "PENDING_REVIEW";
    private static final String VERIFIED_NOT_REVIEWED = "NOT_REVIEWED";

    private final ExpenseReportRepository expenseReportRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final ReceiptRepository receiptRepository;
    private final ApprovalLineItemReviewRepository approvalLineItemReviewRepository;
    private final BudgetEncumbranceRepository budgetEncumbranceRepository;
    private final CashAdvanceAdjustmentRepository cashAdvanceAdjustmentRepository;
    private final CashAdvanceRepaymentRepository cashAdvanceRepaymentRepository;

    /** Optional so tests that build the calculator directly still work; without it a card request owes nothing. */
    private CardAdvanceSpend cardSpend;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCardSpend(CardAdvanceSpend cardSpend) {
        this.cardSpend = cardSpend;
    }

    /** Payment method of a repayment that records Finance bypassing a company card salary deduction. */
    public static final String BYPASS_METHOD = "BYPASSED";

    public CashAdvanceUtilizationResponse calculate(CashAdvance advance) {
        UUID advanceId = advance.getAdvanceId();

        List<ExpenseReport> reports = expenseReportRepository.findByCashAdvance_AdvanceIdOrderByCreatedAtAsc(advanceId);

        Map<UUID, BigDecimal> reservedByReport = reservedAmountByReport(advanceId);

        List<LinkedReport> linkedReports = new ArrayList<>();
        Map<String, CategoryAccumulator> categories = new LinkedHashMap<>();

        BigDecimal claimed = BigDecimal.ZERO;
        BigDecimal approved = BigDecimal.ZERO;
        BigDecimal returned = BigDecimal.ZERO;
        BigDecimal pending = BigDecimal.ZERO;
        BigDecimal reimbursementOwed = BigDecimal.ZERO;
        BigDecimal inApproval = BigDecimal.ZERO;
        boolean cardRequest = CorporateCardServiceImpl.isCardAdvance(advance);

        for (ExpenseReport report : reports) {
            UUID reportId = report.getReportId();
            List<ExpenseLineItem> lines = expenseLineItemRepository.findByReport_ReportId(reportId);
            Map<UUID, List<Receipt>> receiptsByLine = receiptsByLine(reportId);
            Map<UUID, List<ApprovalLineItemReview>> reviewsByLine = reviewsByLine(reportId);

            BigDecimal reportClaimed = BigDecimal.ZERO;

            for (ExpenseLineItem line : lines) {
                // On a cash advance, company-card lines were paid by the company (corporate card flow): they are never
                // spent from the advance, so they neither use it nor hold its balance while in approval.
                if (!cardRequest && line.getEmployeePaymentMethod() == com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD) {
                    continue;
                }
                BigDecimal amount = lineAmount(line);
                List<Receipt> receipts = receiptsByLine.getOrDefault(line.getLineItemId(), List.of());
                String verification = verificationStatus(reviewsByLine.getOrDefault(line.getLineItemId(), List.of()));

                reportClaimed = reportClaimed.add(amount);
                claimed = claimed.add(amount);
                switch (verification) {
                    case VERIFIED_APPROVED -> approved = approved.add(amount);
                    case VERIFIED_RETURNED -> returned = returned.add(amount);
                    default -> pending = pending.add(amount);
                }

                CategoryAccumulator category = categories.computeIfAbsent(
                        categoryKey(line.getCategory()), k -> new CategoryAccumulator(line.getCategory()));
                category.add(line, amount, verification, receipts);
            }

            linkedReports.add(new LinkedReport(
                    reportId,
                    report.getReportNumber(),
                    report.getReportStatus() != null ? report.getReportStatus().name() : null,
                    reportClaimed,
                    reservedByReport.getOrDefault(reportId, BigDecimal.ZERO)));
            // A report still in approval owes nothing yet: its reimbursable amount is the gross claim until approval
            // sets it to what the advance does not absorb. Its claim is held against the advance instead.
            if (isOpen(report)) {
                inApproval = inApproval.add(reportClaimed);
            } else {
                reimbursementOwed = reimbursementOwed.add(CashAdvanceBalanceRules.reimbursementStillOwed(report));
            }
        }

        List<CashAdvanceAdjustment> adjustments = cashAdvanceAdjustmentRepository.findByCashAdvance_AdvanceId(advanceId);
        List<CashAdvanceRepayment> repayments = cashAdvanceRepaymentRepository.findByCashAdvance_AdvanceId(advanceId);

        BigDecimal approvedUtilization = sum(adjustments.stream().filter(a -> a.isActive()).map(CashAdvanceAdjustment::getAdjustedAmount));
        BigDecimal totalRepaid = sum(repayments.stream().map(CashAdvanceRepayment::getAmount));
        BigDecimal submittedReservations = reservedByReport.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal advanceAmount = nz(advance.getAmount());
        boolean isCard = cardRequest;
        CardAdvanceSpend.Figures cardFigures = isCard && cardSpend != null ? cardSpend.figures(advance) : CardAdvanceSpend.Figures.NONE;
        // The outstanding figure comes from the records. The stored balance is only compared with it. A card request owes
        // only its spend above the accepted limit (see CardAdvanceSpend), never the unused limit.
        BigDecimal outstanding = isCard
                ? cardFigures.excess().subtract(totalRepaid).max(BigDecimal.ZERO)
                : CashAdvanceBalanceRules.ledgerBalance(advance, approvedUtilization, totalRepaid);
        boolean balanceConsistent = outstanding.compareTo(nz(advance.getOutstandingBalance())) == 0;

        boolean closed = CLOSED.equalsIgnoreCase(advance.getStatus());
        // Expenses in approval will be set against the advance when approved, so that part of the balance is held for
        // them. Only the rest can be settled now. On a card request the spend in approval can still be rejected, so
        // nothing is settled until the trip's reports are final.
        BigDecimal settleable = closed ? BigDecimal.ZERO
                : isCard ? (inApproval.signum() > 0 ? BigDecimal.ZERO : outstanding)
                : outstanding.subtract(inApproval).max(BigDecimal.ZERO);
        CashAdvanceUtilizationResponse.CardSettlement card = isCard ? cardSettlement(cardFigures, repayments) : null;

        return new CashAdvanceUtilizationResponse(
                advanceId,
                advance.getCurrency() != null ? advance.getCurrency().getCurrencyCode() : null,
                advanceAmount,
                claimed,
                approved,
                returned,
                pending,
                submittedReservations,
                approvedUtilization,
                totalRepaid,
                repayments.size(),
                outstanding,
                balanceConsistent,
                advance.getStatus(),
                closureStatus(closed, outstanding, settleable),
                closed,
                reimbursementOwed,
                linkedReports,
                categories.values().stream().map(CategoryAccumulator::toResponse).toList(),
                inApproval,
                settleable,
                card);
    }

    /** The card part of a card request's settlement: limit, spend, excess, and how the excess was cleared. */
    private static CashAdvanceUtilizationResponse.CardSettlement cardSettlement(CardAdvanceSpend.Figures f,
                                                                              List<CashAdvanceRepayment> repayments) {
        List<CashAdvanceUtilizationResponse.CardBypass> bypasses = repayments.stream()
                .filter(CashAdvanceUtilizationCalculator::isBypass)
                .map(r -> new CashAdvanceUtilizationResponse.CardBypass(r.getRepaymentId(), r.getAmount(), r.getNotes(),
                        r.getRepaidBy(), r.getRepaidAt()))
                .toList();
        BigDecimal bypassed = sum(bypasses.stream().map(CashAdvanceUtilizationResponse.CardBypass::amount));
        BigDecimal recovered = sum(repayments.stream().filter(r -> !isBypass(r)).map(CashAdvanceRepayment::getAmount));
        return new CashAdvanceUtilizationResponse.CardSettlement(f.accepted(), f.spent(), f.excess(), recovered, bypassed,
                f.cardGiven(), f.cardReturned(), bypasses);
    }

    /** True for a repayment that records Finance bypassing the salary deduction of a card request. */
    public static boolean isBypass(CashAdvanceRepayment r) {
        return BYPASS_METHOD.equalsIgnoreCase(r.getPaymentMethod());
    }

    // ------------------------------------------------------------ helpers

    private Map<UUID, BigDecimal> reservedAmountByReport(UUID advanceId) {
        Map<UUID, BigDecimal> byReport = new HashMap<>();
        List<BudgetEncumbrance> active = budgetEncumbranceRepository
                .findByReport_CashAdvance_AdvanceIdAndStatus(advanceId, BudgetEncumbranceStatus.ACTIVE);
        for (BudgetEncumbrance encumbrance : active) {
            byReport.merge(encumbrance.getReport().getReportId(), nz(encumbrance.getAmount()), BigDecimal::add);
        }
        return byReport;
    }

    private Map<UUID, List<Receipt>> receiptsByLine(UUID reportId) {
        Map<UUID, List<Receipt>> byLine = new HashMap<>();
        for (Receipt receipt : receiptRepository.findByReport_ReportId(reportId)) {
            if (receipt.getLineItem() == null || isRejectedLateReceipt(receipt)) {
                // A late receipt Finance rejected is not proof of the expense, so it neither counts as a receipt
                // nor is linked as one.
                continue;
            }
            byLine.computeIfAbsent(receipt.getLineItem().getLineItemId(), k -> new ArrayList<>()).add(receipt);
        }
        return byLine;
    }

    private static boolean isRejectedLateReceipt(Receipt receipt) {
        return Receipt.ATTACHMENT_LATE.equals(receipt.getAttachmentKind())
                && Receipt.VERIFICATION_REJECTED.equals(receipt.getVerificationStatus());
    }

    private Map<UUID, List<ApprovalLineItemReview>> reviewsByLine(UUID reportId) {
        Map<UUID, List<ApprovalLineItemReview>> byLine = new HashMap<>();
        for (ApprovalLineItemReview review : approvalLineItemReviewRepository.findByLineItem_Report_ReportId(reportId)) {
            byLine.computeIfAbsent(review.getLineItem().getLineItemId(), k -> new ArrayList<>()).add(review);
        }
        return byLine;
    }

    /**
     * A line is APPROVED only when it has a review and every level has approved it. Any NEEDS_CORRECTION makes
     * it RETURNED. Anything else (including lines with no review yet) is still pending.
     */
    static String verificationStatus(List<ApprovalLineItemReview> reviews) {
        if (reviews.isEmpty()) {
            return VERIFIED_NOT_REVIEWED;
        }
        if (reviews.stream().anyMatch(r -> r.getStatus() == LineItemReviewStatus.NEEDS_CORRECTION)) {
            return VERIFIED_RETURNED;
        }
        if (reviews.stream().allMatch(r -> r.getStatus() == LineItemReviewStatus.APPROVED)) {
            return VERIFIED_APPROVED;
        }
        return VERIFIED_PENDING;
    }

    /** Base-currency amount, falling back to the claimed amount when the base figure has not been stored. */
    static BigDecimal lineAmount(ExpenseLineItem line) {
        return nz(line.getBaseAmount() != null ? line.getBaseAmount() : line.getAmount());
    }

    /** True for a linked report whose expenses are not final yet (draft, in approval, sent back). */
    static boolean isOpen(ExpenseReport report) {
        return report.getReportStatus() != null
                && CashAdvanceSettlementReadiness.OPEN_REPORT_STATUSES.contains(report.getReportStatus());
    }

    static String closureStatus(boolean closed, BigDecimal outstanding, BigDecimal settleable) {
        if (closed) {
            return CLOSED;
        }
        int sign = outstanding.signum();
        if (sign > 0) {
            return settleable.signum() > 0 ? "REPAYMENT_DUE" : "AWAITING_EXPENSE_APPROVAL";
        }
        if (sign < 0) {
            return "REIMBURSEMENT_DUE";
        }
        return "PENDING_CLOSURE";
    }

    private static String categoryKey(ExpenseCategory category) {
        return category != null && category.getCategoryId() != null
                ? category.getCategoryId().toString()
                : UNCATEGORIZED;
    }

    private static BigDecimal sum(java.util.stream.Stream<BigDecimal> values) {
        return values.filter(v -> v != null).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /** Per-category running totals plus its line detail. */
    private static final class CategoryAccumulator {

        private final ExpenseCategory category;
        private final List<LineUtilization> lines = new ArrayList<>();
        private BigDecimal claimed = BigDecimal.ZERO;
        private BigDecimal approved = BigDecimal.ZERO;
        private BigDecimal returned = BigDecimal.ZERO;
        private BigDecimal pending = BigDecimal.ZERO;
        private int missingReceipts;

        CategoryAccumulator(ExpenseCategory category) {
            this.category = category;
        }

        void add(ExpenseLineItem line, BigDecimal amount, String verification, List<Receipt> receipts) {
            claimed = claimed.add(amount);
            switch (verification) {
                case VERIFIED_APPROVED -> approved = approved.add(amount);
                case VERIFIED_RETURNED -> returned = returned.add(amount);
                default -> pending = pending.add(amount);
            }
            if (isReceiptRequired() && receipts.isEmpty()) {
                missingReceipts++;
            }
            List<ReceiptLink> links = receipts.stream()
                    .sorted(Comparator.comparing(Receipt::getUploadedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(r -> new ReceiptLink(r.getReceiptId(), r.getOriginalFileName(), r.getContentType()))
                    .toList();
            lines.add(new LineUtilization(
                    line.getLineItemId(),
                    line.getReport() != null ? line.getReport().getReportId() : null,
                    line.getExpenseDate(),
                    line.getMerchantName(),
                    line.getDescription(),
                    amount,
                    verification,
                    links));
        }

        CategoryUtilization toResponse() {
            return new CategoryUtilization(
                    category != null ? category.getCategoryId() : null,
                    category != null ? category.getCategoryCode() : null,
                    category != null ? category.getCategoryName() : "Uncategorized",
                    isReceiptRequired(),
                    lines.size(),
                    missingReceipts,
                    claimed,
                    approved,
                    returned,
                    pending,
                    List.copyOf(lines));
        }

        private boolean isReceiptRequired() {
            return category != null && Boolean.TRUE.equals(category.getReceiptRequired());
        }
    }
}
