package org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.workprogress.billing.payment.BillPaymentAuthority;
import org.tornotron.echno_backend.modules.workprogress.billing.service.BillingSupport;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.user.User;

/**
 * The check a signature makes (#1211): it reads the authorizer under the row lock, and a signature that
 * began under another naming of the authorizer is refused as a change, not judged afresh, unless the
 * signer's role holds the authority, which the naming does not touch.
 */
class PaymentAuthorizersSigningTest {

    private static final long ORG = 1L;
    private static final long PROJECT = 10L;
    private static final long MEERA_USER = 100L;
    private static final long ARUN_USER = 200L;

    private final ProjectPaymentAuthorizerRepository rows = mock(ProjectPaymentAuthorizerRepository.class);
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final CallerAccess access = mock(CallerAccess.class);
    private PaymentAuthorizers authorizers;

    private final UUID rowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        authorizers = new PaymentAuthorizers(rows, mock(ProjectPaymentAuthorizerChangeRepository.class), employees,
                mock(ProjectRepository.class), mock(BillingSupport.class), access, Clock.systemUTC());
        Employee meera = employee(1L, "Meera", MEERA_USER);
        Employee arun = employee(2L, "Arun", ARUN_USER);
        when(employees.findByIdAndOrganizationIdWithUser(1L, ORG)).thenReturn(Optional.of(meera));
        when(employees.findByIdAndOrganizationIdWithUser(2L, ORG)).thenReturn(Optional.of(arun));
    }

    @Test
    void theNamedAuthorizerSignsWhenNothingChangedAndTheRowIsReadUnderTheLock() {
        names(1L, 0);
        PaymentAuthorizers.Stamp startedUnder = new PaymentAuthorizers.Stamp(rowId, 0);

        assertThat(authorizers.requireForSigning(ORG, PROJECT, MEERA_USER, startedUnder))
                .isEqualTo(BillPaymentAuthority.PROJECT_AUTHORIZER);
        verify(rows).lockForProject(ORG, PROJECT);
        verify(rows, never()).findForProject(anyLong(), anyLong());
    }

    @Test
    void aSignatureBegunUnderTheOutgoingAuthorizerIsRefusedAsAChange() {
        names(2L, 1);
        PaymentAuthorizers.Stamp startedUnder = new PaymentAuthorizers.Stamp(rowId, 0);

        assertThatThrownBy(() -> authorizers.requireForSigning(ORG, PROJECT, MEERA_USER, startedUnder))
                .isInstanceOfSatisfying(PaymentAuthorizerChangedException.class,
                        e -> assertThat(e.getCurrentAuthorizer()).isEqualTo("Arun"))
                .hasMessageContaining("was not recorded")
                .hasMessageContaining("now Arun");
    }

    @Test
    void theIncomingAuthorizerCannotSignOnARequestBegunBeforeTheyWereNamedEither() {
        names(2L, 1);
        assertThatThrownBy(() -> authorizers.requireForSigning(ORG, PROJECT, ARUN_USER,
                new PaymentAuthorizers.Stamp(rowId, 0)))
                .isInstanceOf(PaymentAuthorizerChangedException.class);
    }

    @Test
    void clearingTheAuthorizerMeanwhileIsAChangeThatNamesNoOne() {
        when(rows.lockForProject(ORG, PROJECT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authorizers.requireForSigning(ORG, PROJECT, MEERA_USER,
                new PaymentAuthorizers.Stamp(rowId, 0)))
                .isInstanceOfSatisfying(PaymentAuthorizerChangedException.class,
                        e -> assertThat(e.getCurrentAuthorizer()).isNull())
                .hasMessageContaining("no active payment authorizer");
    }

    @Test
    void namingSomeoneWhereNoOneWasNamedIsAChangeToo() {
        names(1L, 0);
        assertThatThrownBy(() -> authorizers.requireForSigning(ORG, PROJECT, MEERA_USER, PaymentAuthorizers.Stamp.NONE))
                .isInstanceOf(PaymentAuthorizerChangedException.class);
    }

    @Test
    void aSignerWhoseRoleHoldsTheAuthorityIsNotAffectedByTheChange() {
        names(2L, 1);
        when(access.canOn(PROJECT, "progress-bills", "authorize-payment")).thenReturn(true);

        assertThat(authorizers.requireForSigning(ORG, PROJECT, MEERA_USER, new PaymentAuthorizers.Stamp(rowId, 0)))
                .isEqualTo(BillPaymentAuthority.ROLE_PERMISSION);
    }

    @Test
    void withoutAStampItOnlyLocksAndJudgesTheCurrentAuthorizer() {
        names(2L, 1);
        assertThat(authorizers.requireForSigning(ORG, PROJECT, ARUN_USER, null))
                .isEqualTo(BillPaymentAuthority.PROJECT_AUTHORIZER);
        assertThatThrownBy(() -> authorizers.requireForSigning(ORG, PROJECT, MEERA_USER, null))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Only this project's payment authorizer, Arun");
    }

    @Test
    void theStampOfAProjectIsItsRowAndVersionOrNone() {
        names(1L, 3);
        Optional<ProjectPaymentAuthorizer> row = rows.lockForProject(ORG, PROJECT);
        when(rows.findForProject(ORG, PROJECT)).thenReturn(row);
        assertThat(authorizers.stampOf(ORG, PROJECT)).isEqualTo(new PaymentAuthorizers.Stamp(rowId, 3));

        when(rows.findForProject(ORG, PROJECT)).thenReturn(Optional.empty());
        assertThat(authorizers.stampOf(ORG, PROJECT)).isEqualTo(PaymentAuthorizers.Stamp.NONE);
    }

    private void names(long employeeId, int version) {
        ProjectPaymentAuthorizer row = new ProjectPaymentAuthorizer();
        row.setId(rowId);
        row.setProjectId(PROJECT);
        row.setEmployeeId(employeeId);
        row.setVersion(version);
        when(rows.lockForProject(ORG, PROJECT)).thenReturn(Optional.of(row));
    }

    private static Employee employee(long id, String name, long userId) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        Employee employee = mock(Employee.class);
        when(employee.getId()).thenReturn(id);
        when(employee.getEmployeeName()).thenReturn(name);
        when(employee.getUser()).thenReturn(user);
        when(employee.getStatus()).thenReturn(EmployeeStatus.active);
        return employee;
    }
}
