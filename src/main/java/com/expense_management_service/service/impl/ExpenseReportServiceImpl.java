package com.expense_management_service.service.impl;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.EmployeeInactiveException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.ExpenseReportRequest;
import com.expense_management_service.dto.response.ExpenseReportResponse;
import com.expense_management_service.dto.response.PageResponse;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.integration.ums.UmsClient;
import com.expense_management_service.integration.ums.dto.UmsUserResponse;
import com.expense_management_service.entity.PolicyViolation;
import com.expense_management_service.mapper.ExpenseReportMapper;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.PolicyViolationRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import com.expense_management_service.service.ExpenseReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.expense_management_service.dto.response.ExpenseDateRangeResponse;
import com.expense_management_service.entity.ExpenseLineItem;
import java.util.Objects;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;

@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class ExpenseReportServiceImpl implements ExpenseReportService {

    private static final String STATUS_ACTIVE = "ACTIVE";

    private final ExpenseReportRepository expenseReportRepository;
    private final CostCenterRepository costCenterRepository;
    private final CurrencyRepository currencyRepository;
    private final UmsClient umsClient;
    private final CurrentUserService currentUserService;

    /** A manager may read their direct reports' submitted reports (see TeamReportAccess). Optional so tests can omit it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.security.TeamReportAccess teamReportAccess;
    private final ExpenseReportMapper expenseReportMapper;
    private final PolicyViolationRepository policyViolationRepository;
    private final com.expense_management_service.repository.CashAdvanceRepository cashAdvanceRepository;

    /**
     * Advance statuses in which the employee may attach expenses to settle it. OVERDUE is included: late bills are still
     * the cheapest way to clear the money, the advance stays OVERDUE until its balance is zero, and the report carries a
     * late-submission note for the approver.
     */
    private static final java.util.Set<String> LINKABLE_ADVANCE_STATUSES = java.util.Set.of(
            "DISBURSED", "IN_PROGRESS", "EXPENSE_SUBMITTED", "EXPENSE_VERIFIED",
            "SETTLEMENT_PENDING", "PARTIALLY_ADJUSTED", "PARTIALLY_SETTLED", "OVERDUE");

    /** Minimum character length for the business purpose free-text field — configurable per FR: "minimum 10 characters (configurable)". */
    @Value("${expense-report.business-purpose.min-length:10}")
    private int businessPurposeMinLength;

    /** The business clock: real time in the business zone, or the development override. Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    /** Length of a cash advance's spending window. Same setting the line-item service reads. */
    @Value("${expense.submission.deadline-days:30}")
    private int submissionDeadlineDays = SubmissionDeadlinePolicy.DEFAULT_DEADLINE_DAYS;

    @Override
    public ExpenseReportResponse create(ExpenseReportRequest request) {
        CurrentUser caller = currentUserService.getCurrentUser();
        assertEmployeeActive(caller);
        assertBusinessPurposeLongEnough(request.businessPurpose());
        assertTripRange(request);

        String fiscalYear = currentFiscalYear();
        assertTitleNotDuplicate(caller.employeeId(), fiscalYear, request.title(), null);

        CostCenter costCenter = findActiveCostCenter(request.costCenterId());
        Currency currency = findActiveCurrency(request.currencyId());

        com.expense_management_service.entity.CashAdvance linkedAdvance =
                request.cashAdvanceId() != null
                        ? findLinkableAdvance(request.cashAdvanceId(), caller.employeeId())
                        : null;

        ExpenseReport entity = expenseReportMapper.toEntity(request);
        entity.setEmployeeId(caller.employeeId());
        entity.setFiscalYear(fiscalYear);
        entity.setReportStatus(ReportStatus.DRAFT);
        entity.setReportNumber(generateReportNumber(fiscalYear));
        entity.setCostCenter(costCenter);
        entity.setCurrency(currency);
        entity.setTotalAmount(java.math.BigDecimal.ZERO);
        entity.setReimbursableAmount(java.math.BigDecimal.ZERO);
        entity.setCashAdvance(linkedAdvance);

        ExpenseReport saved = expenseReportRepository.save(entity);
        log.info("Created Draft expense report {} for employee {}{}", saved.getReportNumber(), saved.getEmployeeId(),
                linkedAdvance != null ? " linked to cash advance " + linkedAdvance.getAdvanceId() : "");
        return toResponse(saved);
    }

    /**
     * The advance a report may settle: it must exist, belong to the caller, and be in a status where
     * expenses are being settled. Anything else is rejected rather than linked silently.
     */
    private com.expense_management_service.entity.CashAdvance findLinkableAdvance(UUID advanceId, String employeeId) {
        com.expense_management_service.entity.CashAdvance advance = cashAdvanceRepository.findById(advanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Cash advance not found with id: " + advanceId));

        if (advance.getEmployeeId() == null || !advance.getEmployeeId().trim().equalsIgnoreCase(employeeId)) {
            throw new BusinessRuleViolationException("This cash advance belongs to another employee.");
        }

        String status = advance.getStatus() != null ? advance.getStatus().toUpperCase() : "";
        // A company card request takes its trip's expenses once the card is issued: no cash is paid on it, and the
        // report is what the issued card is charged on.
        if (CorporateCardServiceImpl.isCardAdvance(advance)) {
            if (!CorporateCardServiceImpl.CARD_ISSUED.equals(status)) {
                throw new BusinessRuleViolationException(
                        "Expenses can be added to a company card request once Finance has issued the card. Current status: "
                                + advance.getStatus());
            }
            return advance;
        }
        if (!LINKABLE_ADVANCE_STATUSES.contains(status)) {
            throw new BusinessRuleViolationException(
                    "Expenses can be linked only to a disbursed advance awaiting settlement. Current status: "
                            + advance.getStatus());
        }
        // The status is not enough: expenses settle cash the employee actually received, so the advance must be paid out.
        boolean paidOut = advance.getDisbursedAt() != null
                || (advance.getDisbursedAmount() != null && advance.getDisbursedAmount().signum() > 0);
        if (!paidOut) {
            throw new BusinessRuleViolationException(
                    "This cash advance has not been disbursed yet. An expense report can be linked once Finance pays it out.");
        }
        return advance;
    }

    @Override
    public ExpenseReportResponse update(UUID reportId, ExpenseReportRequest request) {
        ExpenseReport entity = findEntity(reportId);
        assertOwnerOrAdmin(entity);
        assertEditable(entity);
        assertBusinessPurposeLongEnough(request.businessPurpose());
        assertTripRange(request);
        assertTitleNotDuplicate(entity.getEmployeeId(), entity.getFiscalYear(), request.title(), reportId);

        boolean tripDatesChanged = !Objects.equals(entity.getTripStartDate(), request.tripStartDate())
                || !Objects.equals(entity.getTripEndDate(), request.tripEndDate());
        expenseReportMapper.updateEntity(entity, request);
        entity.setCostCenter(findActiveCostCenter(request.costCenterId()));
        entity.setCurrency(findActiveCurrency(request.currencyId()));
        if (tripDatesChanged) {
            assertLineItemsWithinRange(entity);
        }

        ExpenseReport saved = expenseReportRepository.save(entity);
        log.info("Updated expense report {}", reportId);
        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public ExpenseReportResponse getById(UUID reportId) {
        ExpenseReport entity = findEntity(reportId);
        assertViewable(entity);
        return toResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExpenseReportResponse> getAll(Pageable pageable) {
        return getAll(pageable, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExpenseReportResponse> getAll(Pageable pageable, String status, String search) {
        // Always the caller's own reports, whatever their role — this backs "My Expenses" and the
        // personal dashboard. Reviewers (Admin/Manager/Finance/AP) reach other employees' reports
        // through their own queues, and can still open one directly via getById/assertViewable.
        CurrentUser caller = currentUserService.getCurrentUser();
        String normalizedQuery = sanitizeSearch(search);
        ReportStatus normalizedStatus = parseStatus(status);

        var page = (normalizedStatus == null && normalizedQuery == null)
                ? expenseReportRepository.findByEmployeeId(caller.employeeId(), pageable)
                : expenseReportRepository.searchByEmployeeIdAndStatusAndQuery(
                        caller.employeeId(), normalizedStatus, normalizedQuery, pageable);

        return PageResponse.of(page.map(this::toResponse));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExpenseReportResponse> getAll(Pageable pageable, String status, String search, String type) {
        String normalizedType = type == null ? "" : type.trim().toUpperCase();
        if (normalizedType.isEmpty()) {
            return getAll(pageable, status, search);
        }
        if (!normalizedType.equals("EXPENSE") && !normalizedType.equals("SETTLEMENT")) {
            throw new BusinessRuleViolationException("Unknown report type '" + type + "'. Use EXPENSE or SETTLEMENT.");
        }
        CurrentUser caller = currentUserService.getCurrentUser();
        var page = expenseReportRepository.searchByEmployeeIdAndStatusAndQueryAndType(
                caller.employeeId(), parseStatus(status), sanitizeSearch(search), normalizedType.equals("SETTLEMENT"), pageable);
        return PageResponse.of(page.map(this::toResponse));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExpenseReportResponse> getSubmittedForEmployees(java.util.Collection<String> employeeIds,
                                                                        Pageable pageable, String status, String search) {
        if (employeeIds.isEmpty()) {
            return PageResponse.of(org.springframework.data.domain.Page.<ExpenseReportResponse>empty(pageable));
        }
        var page = expenseReportRepository.searchByEmployeeIds(
                employeeIds, ReportStatus.DRAFT, parseStatus(status), sanitizeSearch(search), pageable);
        return PageResponse.of(page.map(this::toResponse));
    }

    @Override
    public void delete(UUID reportId) {
        ExpenseReport entity = findEntity(reportId);
        assertOwnerOrAdmin(entity);
        if (!entity.getReportStatus().isDeletable()) {
            throw new BusinessRuleViolationException(
                    "Expense report cannot be deleted in status " + entity.getReportStatus() + " — only a Draft report may be deleted");
        }
        expenseReportRepository.delete(entity);
        log.info("Deleted Draft expense report {}", reportId);
    }

    private ReportStatus parseStatus(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return null;
        }
        try {
            return ReportStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private String sanitizeSearch(String search) {
        if (search == null) {
            return null;
        }
        String sanitized = search.trim();
        return sanitized.isEmpty() ? null : sanitized;
    }

    private void assertEmployeeActive(CurrentUser caller) {
        UmsUserResponse umsUser = umsClient.getAllUsers().stream()
                .filter(user -> caller.uuid().equals(user.userUuid()))
                .findFirst()
                .orElseThrow(() -> new EmployeeInactiveException(
                        "Your UMS account could not be verified. Please contact HR Support to resolve this before creating an expense report."));

        if (!umsUser.isActive()) {
            throw new EmployeeInactiveException(
                    "Your account is marked Inactive in UMS. Expense reports cannot be created while inactive — please contact HR Support to reactivate your account.");
        }
    }

    private void assertTripRange(ExpenseReportRequest request) {
        if (!SubmissionDeadlinePolicy.isValidTripRange(request.tripStartDate(), request.tripEndDate())) {
            throw new BusinessRuleViolationException("The trip end date cannot be before the start date.");
        }
        assertReportingPeriod(request.reportingPeriodStart(), request.reportingPeriodEnd(), businessToday());
    }

    /**
     * Lines already on the report must still fit the permitted dates once the trip dates change. Otherwise the
     * report would hold lines the employee can no longer date.
     */
    private void assertLineItemsWithinRange(ExpenseReport report) {
        if (report.getExpenseLineItems() == null) {
            return;
        }
        ExpenseDateRangeResponse range = ExpenseDatePolicy.range(report, businessToday(), submissionDeadlineDays);
        for (ExpenseLineItem line : report.getExpenseLineItems()) {
            try {
                ExpenseDatePolicy.assertAllowed(range, line.getExpenseDate());
            } catch (IllegalArgumentException ex) {
                throw new BusinessRuleViolationException(
                        "These trip dates would leave an expense line outside the permitted dates. " + ex.getMessage());
            }
        }
    }

    private LocalDate businessToday() {
        return LocalDate.now(clock);
    }

    /** Shared by create, update and submit so the same rule applies on every path. */
    static void assertReportingPeriod(LocalDate reportingPeriodStart, LocalDate reportingPeriodEnd, LocalDate today) {
        if (reportingPeriodEnd != null && reportingPeriodEnd.isAfter(today)) {
            throw new BusinessRuleViolationException("The reporting period cannot end in the future.");
        }
        if (!SubmissionDeadlinePolicy.isValidReportingPeriod(reportingPeriodStart, reportingPeriodEnd, today)) {
            throw new BusinessRuleViolationException("The reporting period end date cannot be before its start date.");
        }
    }

    private void assertBusinessPurposeLongEnough(String businessPurpose) {
        if (businessPurpose == null || businessPurpose.trim().length() < businessPurposeMinLength) {
            throw new IllegalArgumentException(
                    "businessPurpose must be at least " + businessPurposeMinLength + " characters long");
        }
    }

    private void assertTitleNotDuplicate(String employeeId, String fiscalYear, String title, UUID currentReportId) {
        expenseReportRepository.findByEmployeeIdAndFiscalYearAndTitleIgnoreCase(employeeId, fiscalYear, title)
                .ifPresent(existing -> {
                    if (!existing.getReportId().equals(currentReportId)) {
                        throw new DuplicateResourceException(
                                "An expense report titled '" + title + "' already exists for fiscal year " + fiscalYear);
                    }
                });
    }

    private void assertOwnerOrAdmin(ExpenseReport entity) {
        CurrentUser caller = currentUserService.getCurrentUser();
        if (hasRole(caller, RoleConstants.ADMIN)) {
            return;
        }
        if (!entity.getEmployeeId().equals(caller.employeeId())) {
            throw new AccessDeniedException("You can only modify your own expense report");
        }
    }

    private void assertViewable(ExpenseReport entity) {
        CurrentUser caller = currentUserService.getCurrentUser();
        if (isPrivilegedReviewer(caller)) {
            return;
        }
        if (teamReportAccess != null && teamReportAccess.isDirectManager(entity, caller.employeeId())) {
            return;
        }
        if (!entity.getEmployeeId().equals(caller.employeeId())) {
            throw new AccessDeniedException("You can only view your own expense report");
        }
    }

    private void assertEditable(ExpenseReport entity) {
        if (!entity.getReportStatus().isEditable()) {
            throw new BusinessRuleViolationException(
                    "Expense report cannot be edited in status " + entity.getReportStatus());
        }
    }

    private boolean isPrivilegedReviewer(CurrentUser caller) {
        return hasRole(caller, RoleConstants.ADMIN) || hasRole(caller, RoleConstants.FINANCE)
                || hasRole(caller, RoleConstants.MANAGER) || hasRole(caller, RoleConstants.FINANCE_EXECUTIVE)
                || hasRole(caller, RoleConstants.AP_EXECUTIVE);
    }

    private boolean hasRole(CurrentUser caller, String role) {
        return caller.roles() != null && caller.roles().stream().anyMatch(r -> r.equalsIgnoreCase(role));
    }

    private CostCenter findActiveCostCenter(UUID costCenterId) {
        CostCenter costCenter = costCenterRepository.findById(costCenterId)
                .orElseThrow(() -> new ResourceNotFoundException("CostCenter not found with id: " + costCenterId));
        if (!STATUS_ACTIVE.equalsIgnoreCase(costCenter.getStatus())) {
            throw new IllegalArgumentException(
                    "Cost center " + costCenter.getCostCenterCode() + " is not Active and cannot be selected");
        }
        return costCenter;
    }

    private Currency findActiveCurrency(UUID currencyId) {
        Currency currency = currencyRepository.findById(currencyId)
                .orElseThrow(() -> new ResourceNotFoundException("Currency not found with id: " + currencyId));
        if (currency.getStatus() != null && !STATUS_ACTIVE.equalsIgnoreCase(currency.getStatus())) {
            throw new IllegalArgumentException(
                    "Currency " + currency.getCurrencyCode() + " is not Active and cannot be selected");
        }
        return currency;
    }

    private ExpenseReport findEntity(UUID reportId) {
        return expenseReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + reportId));
    }

    /** The fiscal period the report is created in — see {@link #fiscalYearFor}. */
    private String currentFiscalYear() {
        return fiscalYearFor(LocalDate.now());
    }

    /**
     * Fiscal year label in "YYYY-YYYY" form for the fiscal period containing {@code date}, using this
     * organization's April-to-March convention (fiscal year "2026-2027" runs 1 Apr 2026 - 31 Mar 2027).
     * <p>
     * Bug fix (production-readiness follow-up): this used to return the bare calendar year (e.g.
     * "2026"), which could never match a {@code CostCenterBudget.fiscalYear} entered in the required
     * "2026-2027" format — every submission against a real budget failed with "No budget is configured
     * for Cost Center ..." even though one existed, because {@code
     * BudgetEncumbranceServiceImpl.validateAndEncumber} looks the budget up by exact-string {@code
     * report.getFiscalYear()}, and the two values never matched. Extracted as a pure, package-visible
     * function (rather than only inline in {@link #currentFiscalYear}) so the April/March boundary
     * itself is directly unit-testable against fixed dates, without needing to mock "now".
     */
    static String fiscalYearFor(LocalDate date) {
        int startYear = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return startYear + "-" + (startYear + 1);
    }

    private String generateReportNumber(String fiscalYear) {
        return "EXP-" + fiscalYear + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private ExpenseReportResponse toResponse(ExpenseReport entity) {
        boolean editable = entity.getReportStatus().isEditable();
        boolean deletable = entity.getReportStatus().isDeletable();
        List<PolicyViolation> violations = policyViolationRepository.findByLineItem_Report_ReportId(entity.getReportId());
        int unjustified = (int) violations.stream().filter(v -> v.getJustification() == null).count();
        return expenseReportMapper.toResponse(entity, editable, deletable, violations.size(), unjustified);
    }
}
