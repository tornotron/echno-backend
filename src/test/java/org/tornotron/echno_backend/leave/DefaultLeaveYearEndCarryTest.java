package org.tornotron.echno_backend.leave;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.organization.Organization;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The year-end rollover with the default leave types: only Earned Leave carries its unused
 * balance into the new leave year. Casual, Maternity and Paternity open the year at zero.
 *
 * <p>Each case leaves six days unused at the end of the previous cycle and opens the next one
 * through the balance read, the path that applies the carry when carry reconciliation is off (its
 * shipped setting). The policies are the seeder's own, so the rule tested is the data each
 * default carries, not anything keyed on a code.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DefaultLeaveYearEndCarryTest {

    private static final long ORG = 42L;
    private static final long EMPLOYEE = 7L;
    private static final long POLICY = 3L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 15, 9, 0);

    @Mock private LeaveBalanceRepository balanceRepository;
    @Mock private LeavePolicyRepository policyRepository;
    @Mock private LeaveTransactionRepository transactionRepository;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private LeaveTransactionMapper leaveTransactionMapper;
    @Mock private LeaveBalanceMapper leaveBalanceMapper;
    @Mock private LeaveAccrualService leaveAccrualService;

    private LeaveBalanceService service;
    private Organization organization;

    @BeforeEach
    void setUp() {
        service = new LeaveBalanceService(balanceRepository, policyRepository, transactionRepository,
                employeeRepository, leaveTransactionMapper, leaveBalanceMapper, leaveAccrualService,
                LeaveCarryService.disabled(),
                new TransactionRetryTemplate(new TransactionalWorkRunner(), new SimpleMeterRegistry(), 1, 0, 0));
        TenantContext.setCurrentOrgId(ORG);
        organization = new Organization();
        organization.setId(ORG);
        when(leaveAccrualService.calculationTime()).thenReturn(NOW);
        when(leaveBalanceMapper.toDto(any(LeaveBalance.class))).thenReturn(new LeaveBalanceDto(null, null, null, null, null, null, null, null, null, null, null, null, null, null));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private static LeavePolicy defaultPolicy(String code) {
        return LeavePolicyDefaultsSeeder.defaults().stream()
                .filter(p -> code.equals(p.getLeaveTypeCode()))
                .findFirst().orElseThrow();
    }

    private LeaveBalance row(Employee employee, LeavePolicy policy, int year, double accrued) {
        LeaveBalance balance = new LeaveBalance();
        balance.setEmployee(employee);
        balance.setOrganization(organization);
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(0.0);
        balance.setAccrued(accrued);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCarryForwardFromPrevious(0.0);
        return balance;
    }

    @ParameterizedTest(name = "{0} carries {2}")
    @CsvSource({
            "EL, Female, 6.0",
            "CL, Female, 0.0",
            "ML, Female, 0.0",
            "PL, Male,   0.0",
    })
    void onlyEarnedLeaveCarriesIntoTheNewYear(String code, String gender, double expectedCarry) {
        LeavePolicy policy = defaultPolicy(code);
        policy.setId(POLICY);
        policy.setOrganization(organization);

        Employee employee = new Employee();
        employee.setId(EMPLOYEE);
        employee.setOrganization(organization);
        employee.setGender(gender);
        employee.setJoiningDate(LocalDateTime.of(2023, 1, 10, 9, 0));

        int year = LeaveYear.endingYear(policy, NOW.toLocalDate());
        LeaveBalance previous = row(employee, policy, year - 1, 6.0);
        LeaveBalance opened = row(employee, policy, year, 0.0);

        when(employeeRepository.findByIdAndOrganizationId(EMPLOYEE, ORG)).thenReturn(Optional.of(employee));
        when(policyRepository.findByIdAndOrganization_Id(POLICY, ORG)).thenReturn(Optional.of(policy));
        // No row for the new cycle yet: the read inserts it, then locks it.
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(EMPLOYEE, POLICY, year))
                .thenReturn(Optional.empty(), Optional.of(opened));
        when(balanceRepository.lockByEmployeeIdAndLeavePolicyIdAndYear(EMPLOYEE, POLICY, year - 1))
                .thenReturn(Optional.of(previous));

        service.getOrCalculateBalance(EMPLOYEE, POLICY, null);

        assertThat(previous.getAvailableBalance()).as("unused at the end of the last cycle").isEqualTo(6.0);
        assertThat(opened.getCarryForwardFromPrevious()).isEqualTo(expectedCarry);
        assertThat(opened.getOpeningBalance()).isEqualTo(expectedCarry);
    }
}
