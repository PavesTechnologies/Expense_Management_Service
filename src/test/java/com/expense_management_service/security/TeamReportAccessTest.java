package com.expense_management_service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.ReceiptRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A manager may read a direct report's submitted report - never a draft, and never someone else's team. */
class TeamReportAccessTest {

    private static final String MANAGER = "5100010";
    private static final String MEMBER = "5100020";
    private static final String OTHER_MANAGER = "5100030";

    private EmployeeCacheRepository employees;
    private ExpenseReportRepository reports;
    private CurrentUserService currentUser;
    private TeamReportAccess access;
    private final UUID reportId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        employees = mock(EmployeeCacheRepository.class);
        reports = mock(ExpenseReportRepository.class);
        currentUser = mock(CurrentUserService.class);
        access = new TeamReportAccess(employees, reports, mock(ExpenseLineItemRepository.class),
                mock(ReceiptRepository.class), currentUser);
        when(currentUser.getEmployeeId()).thenReturn(MANAGER);
    }

    @Test
    void directManagerCanViewASubmittedReport() {
        givenReport(MEMBER, ReportStatus.PENDING_APPROVAL, MANAGER);

        assertThat(access.canViewReport(reportId)).isTrue();
    }

    @Test
    void managerOfAnotherTeamIsRefused() {
        givenReport(MEMBER, ReportStatus.PENDING_APPROVAL, OTHER_MANAGER);

        assertThat(access.canViewReport(reportId)).isFalse();
    }

    @Test
    void draftsStayPrivateToTheirOwner() {
        givenReport(MEMBER, ReportStatus.DRAFT, MANAGER);

        assertThat(access.canViewReport(reportId)).isFalse();
    }

    @Test
    void unknownReportOrOwnerIsRefused() {
        when(reports.findById(reportId)).thenReturn(Optional.empty());
        assertThat(access.canViewReport(reportId)).isFalse();

        ExpenseReport report = ExpenseReport.builder().reportId(reportId).employeeId(MEMBER)
                .reportStatus(ReportStatus.SUBMITTED).build();
        when(employees.findByEmployeeId(MEMBER)).thenReturn(Optional.empty());
        assertThat(access.isDirectManager(report, MANAGER)).isFalse();
    }

    private void givenReport(String owner, ReportStatus status, String ownersManager) {
        ExpenseReport report = ExpenseReport.builder().reportId(reportId).employeeId(owner).reportStatus(status).build();
        when(reports.findById(reportId)).thenReturn(Optional.of(report));
        when(employees.findByEmployeeId(owner)).thenReturn(Optional.of(
                EmployeeCache.builder().employeeId(owner).managerEmployeeId(ownersManager).build()));
    }
}
