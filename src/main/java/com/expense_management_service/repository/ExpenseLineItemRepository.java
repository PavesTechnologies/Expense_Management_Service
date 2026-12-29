package com.expense_management_service.repository;

import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.enums.ReportStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExpenseLineItemRepository extends JpaRepository<ExpenseLineItem, UUID> {

    /** Lines whose tax snapshot references the code - once any exist, the code's rate is locked. */
    long countByTaxCodeId(UUID taxCodeId);

    List<ExpenseLineItem> findByReport_ReportId(UUID reportId);

    /** Path-scoped lookup — guarantees a line item is only ever addressed through its own parent report. */
    Optional<ExpenseLineItem> findByLineItemIdAndReport_ReportId(UUID lineItemId, UUID reportId);

    /** Cross-report duplicate detection for {@code PolicyRuleType.DUPLICATE_EXPENSE} — same employee, category, date, amount and currency. */
    List<ExpenseLineItem> findByReport_EmployeeIdAndCategory_CategoryIdAndExpenseDateAndAmountAndCurrency_CurrencyId(
            String employeeId, UUID categoryId, LocalDate expenseDate, BigDecimal amount, UUID currencyId);

    /** Vendor-based duplicate detection for {@code PolicyRuleType.DUPLICATE_EXPENSE} — same employee, merchant, date, amount and currency, regardless of category (catches a repeat that was miscategorized). */
    List<ExpenseLineItem> findByReport_EmployeeIdAndMerchantNameIgnoreCaseAndExpenseDateAndAmountAndCurrency_CurrencyId(
            String employeeId, String merchantName, LocalDate expenseDate, BigDecimal amount, UUID currencyId);

    /**
     * Cross-employee duplicate/shared-bill detection for {@code PolicyRuleType.CROSS_EMPLOYEE_DUPLICATE_EXPENSE}
     * — a DIFFERENT employee's line item matching merchant, date, amount and currency, deliberately
     * NOT filtered by category (two employees may categorize a shared bill differently). Excludes
     * counterparty reports still in {@code DRAFT} — an unsubmitted report is unrelated noise and its
     * details shouldn't leak to another employee via this check.
     */
    List<ExpenseLineItem> findByMerchantNameIgnoreCaseAndExpenseDateAndAmountAndCurrency_CurrencyIdAndReport_EmployeeIdNotAndReport_ReportStatusNot(
            String merchantName, LocalDate expenseDate, BigDecimal amount, UUID currencyId, String employeeId, ReportStatus reportStatus);

    /**
     * Confirmed rule (an expense may not be claimed twice): lines of the same employee on OTHER reports that match
     * this merchant (case-insensitive), date, amount and currency. Reports in {@code excludedStatuses} (drafts,
     * cancelled and rejected reports) do not count as a claim.
     */
    @Query("select l from ExpenseLineItem l join l.report r "
            + "where r.employeeId = :employeeId and r.reportId <> :reportId and r.reportStatus not in :excludedStatuses "
            + "and lower(l.merchantName) = lower(:merchantName) and l.expenseDate = :expenseDate "
            + "and l.amount = :amount and l.currency.currencyId = :currencyId")
    List<ExpenseLineItem> findActiveClaimsDuplicating(@Param("employeeId") String employeeId,
            @Param("reportId") UUID reportId,
            @Param("merchantName") String merchantName,
            @Param("expenseDate") LocalDate expenseDate,
            @Param("amount") BigDecimal amount,
            @Param("currencyId") UUID currencyId,
            @Param("excludedStatuses") List<ReportStatus> excludedStatuses);

    /**
     * The line item, locked for the rest of the transaction ({@code PESSIMISTIC_WRITE}), so two concurrent
     * invoice handoffs of the same line run one after the other and the second sees the first's record.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ExpenseLineItem> findWithLockByLineItemId(UUID lineItemId);

    /** Sum of every line item's base-currency amount for a report — the report-level total is always presented in base currency. */
    @Query("select coalesce(sum(l.baseAmount), 0) from ExpenseLineItem l where l.report.reportId = :reportId")
    BigDecimal sumBaseAmountByReportId(@Param("reportId") UUID reportId);

    /**
     * Invoice-team handoff queue (Epic 8): a line item is eligible once it is actually
     * finance-verified — {@code FinanceVerificationReview.status = VERIFIED} on its own current
     * submission cycle, not merely {@code ReportStatus.APPROVED} — is client-billable, and has
     * no active {@code InvoiceSync} handoff record yet. Deliberately requires a real Finance
     * Verification pass rather than treating approval alone as sufficient (see {@code
     * ApprovalWorkflowServiceImpl}: a manager-only flow with no FINANCE_VERIFICATION level never
     * produces a {@code FinanceVerificationReview} row at all, so such a line item correctly
     * never appears here until/unless the business decides otherwise). All four filters are
     * optional (pass {@code null} to skip). Project is joined with LEFT JOIN — a client-billable
     * line item may have a client but no project, and an implicit {@code l.project.x} path would
     * inner-join it out of the queue.
     */
    @Query("""
            SELECT DISTINCT l FROM ExpenseLineItem l LEFT JOIN l.project p, FinanceVerificationReview r
            WHERE r.lineItem = l
              AND r.status = com.expense_management_service.enums.FinanceVerificationStatus.VERIFIED
              AND r.levelInstance.submissionCycle = (
                  SELECT MAX(i2.submissionCycle) FROM ApprovalLevelInstance i2 WHERE i2.report = l.report
              )
              AND l.clientBillable = true
              AND l.report.reportStatus = com.expense_management_service.enums.ReportStatus.APPROVED
              AND NOT EXISTS (
                  SELECT 1 FROM InvoiceSync s WHERE s.lineItem = l AND s.syncStatus = 'HANDED_OFF'
              )
              AND (:clientId IS NULL OR l.resolvedClientId = :clientId)
              AND (:projectId IS NULL OR p.projectId = :projectId)
              AND (:pmsProjectId IS NULL OR p.pmsProjectId = :pmsProjectId)
              AND (:projectCode IS NULL OR p.projectCode = :projectCode)
              AND (:startDate IS NULL OR l.expenseDate >= :startDate)
              AND (:endDate IS NULL OR l.expenseDate <= :endDate)
            ORDER BY l.expenseDate DESC
            """)
    Page<ExpenseLineItem> findEligibleForInvoiceHandoff(
            @Param("clientId") UUID clientId,
            @Param("projectId") UUID projectId,
            @Param("pmsProjectId") Long pmsProjectId,
            @Param("projectCode") String projectCode,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            Pageable pageable);

    /** True once any line names the card: such a card is closed, never deleted. */
    boolean existsByCorporateCard_CardId(UUID cardId);

    /**
     * Latest expense date among the employee's lines charged to the card on or after {@code from}. Used so a card is
     * never returned earlier than an expense the holder already recorded on it. Null when there are none.
     */
    @Query("select max(l.expenseDate) from ExpenseLineItem l where l.corporateCard.cardId = :cardId "
            + "and l.report.employeeId = :employeeId and l.expenseDate >= :from")
    LocalDate findLatestCardExpenseDate(@Param("cardId") UUID cardId, @Param("employeeId") String employeeId,
                                        @Param("from") LocalDate from);

    /**
     * Where a card was charged while one employee held it: per report, the number of lines, the total (base amount,
     * else line amount) and the first and last expense date, for lines dated {@code from}..{@code to} (inclusive).
     * Each row: [reportId (UUID), lineCount (Long), amount (BigDecimal), firstDate (LocalDate), lastDate (LocalDate)].
     */
    @Query("select l.report.reportId, count(l), sum(coalesce(l.baseAmount, l.amount)), min(l.expenseDate), max(l.expenseDate) "
            + "from ExpenseLineItem l where l.corporateCard.cardId = :cardId and l.report.employeeId = :employeeId "
            + "and l.expenseDate >= :from and l.expenseDate <= :to group by l.report.reportId")
    List<Object[]> summarizeCardUsage(@Param("cardId") UUID cardId, @Param("employeeId") String employeeId,
                                      @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * Total charged on a card while one employee held it (base amount, else line amount), for lines dated
     * {@code from}..{@code to} (inclusive). Same lines as {@link #summarizeCardUsage}, so the two always agree.
     * Zero when nothing was charged. Used for the assignment's spending limit.
     */
    @Query("select coalesce(sum(coalesce(l.baseAmount, l.amount)), 0) "
            + "from ExpenseLineItem l where l.corporateCard.cardId = :cardId and l.report.employeeId = :employeeId "
            + "and l.expenseDate >= :from and l.expenseDate <= :to")
    java.math.BigDecimal sumCardSpend(@Param("cardId") UUID cardId, @Param("employeeId") String employeeId,
                                      @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * The employee's lines charged to the card, dated {@code from}..{@code to} (inclusive), that are not yet approved
     * by both the Manager and Finance, with their report. A line counts as approved when its report is in one of
     * {@code settledStatuses} (fully approved or later; also abandoned/rejected reports, which are no claim), or
     * when Finance verified the line on a level that is still in force and no Manager review of it in force is
     * anything but approved. Used to hold back the return of a card until its expenses are through approval.
     */
    @Query("select l from ExpenseLineItem l join fetch l.report r "
            + "where l.corporateCard.cardId = :cardId and r.employeeId = :employeeId "
            + "and l.expenseDate >= :from and l.expenseDate <= :to "
            + "and r.reportStatus not in :settledStatuses "
            + "and not (exists (select f from FinanceVerificationReview f where f.lineItem = l "
            + "    and f.status = com.expense_management_service.enums.FinanceVerificationStatus.VERIFIED "
            + "    and f.levelInstance.status <> com.expense_management_service.enums.LevelInstanceStatus.CANCELLED) "
            + "  and not exists (select m from ApprovalLineItemReview m where m.lineItem = l "
            + "    and m.status <> com.expense_management_service.enums.LineItemReviewStatus.APPROVED "
            + "    and m.levelInstance.status <> com.expense_management_service.enums.LevelInstanceStatus.CANCELLED)) "
            + "order by r.reportId, l.expenseDate")
    List<ExpenseLineItem> findUnapprovedCardLines(@Param("cardId") UUID cardId, @Param("employeeId") String employeeId,
                                                  @Param("from") LocalDate from, @Param("to") LocalDate to,
                                                  @Param("settledStatuses") java.util.Collection<ReportStatus> settledStatuses);

    /**
     * Everything ever charged on each card, one row per card that has lines.
     * Each row: [cardId (UUID), lineCount (Long), amount (BigDecimal: base amount, else line amount)].
     */
    @Query("select l.corporateCard.cardId, count(l), sum(coalesce(l.baseAmount, l.amount)) "
            + "from ExpenseLineItem l where l.corporateCard is not null group by l.corporateCard.cardId")
    List<Object[]> summarizeSpendByCard();

    /**
     * Card spend per month for lines dated {@code from}..{@code to} (all card-paid lines, base amount else line amount).
     * Each row: [year (Integer), month (Integer), amount (BigDecimal)]. Card flow dashboard only.
     */
    @Query("select year(l.expenseDate), month(l.expenseDate), sum(coalesce(l.baseAmount, l.amount)) "
            + "from ExpenseLineItem l where l.corporateCard is not null "
            + "and l.expenseDate >= :from and l.expenseDate <= :to "
            + "group by year(l.expenseDate), month(l.expenseDate)")
    List<Object[]> sumCardSpendByMonth(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** The lines behind {@link #summarizeCardUsage}: every line paid with the card while one employee held it, oldest first. */
    @Query("select l from ExpenseLineItem l join fetch l.report r left join fetch l.category left join fetch l.currency "
            + "where l.corporateCard.cardId = :cardId and r.employeeId = :employeeId "
            + "and l.expenseDate >= :from and l.expenseDate <= :to order by l.expenseDate asc, l.createdAt asc")
    List<ExpenseLineItem> findCardLines(@Param("cardId") UUID cardId, @Param("employeeId") String employeeId,
                                        @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Line items of a fiscal year's reports, except reports in {@code excluded} statuses (with the report loaded). */
    @Query("select l from ExpenseLineItem l join fetch l.report r where r.fiscalYear = :fiscalYear and r.reportStatus not in :excluded")
    List<ExpenseLineItem> findForBudgetUsage(@Param("fiscalYear") String fiscalYear,
                                             @Param("excluded") java.util.Collection<ReportStatus> excluded);

    /**
     * Company card lines (a corporate card set) of a fiscal year's reports, except reports in {@code excluded} statuses,
     * with the report and card loaded. Used for card budget spend.
     */
    @Query("select l from ExpenseLineItem l join fetch l.report r join fetch l.corporateCard c "
            + "where lower(r.fiscalYear) = lower(:fiscalYear) and r.reportStatus not in :excluded")
    List<ExpenseLineItem> findCardLinesForBudget(@Param("fiscalYear") String fiscalYear,
                                                 @Param("excluded") java.util.Collection<ReportStatus> excluded);
}
