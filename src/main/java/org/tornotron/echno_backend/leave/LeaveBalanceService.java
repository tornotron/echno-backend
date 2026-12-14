package org.tornotron.echno_backend.leave;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.tornotron.echno_backend.leave.mapper.LeaveBalanceMapper;
import org.tornotron.echno_backend.leave.mapper.LeaveTransactionMapper;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceAdjustmentDto;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceDto;
import org.tornotron.echno_backend.leave.dto.LeaveBalanceSummaryDto;
import org.tornotron.echno_backend.leave.dto.LeaveTransactionDto;
import org.tornotron.echno_backend.leave.enums.TransactionType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Reads, initializes, and adjusts employee leave balances, and exposes the transaction ledger.
 *
 * <p>Lazily creates a balance row on first access (applying prior-year carry-forward within the
 * policy limit) and recomputes accrual when a new month has passed. Manual adjustments lock the
 * balance row so concurrent read-modify-write cannot lose updates or overdraw, and every
 * adjustment writes a {@link LeaveTransaction} for audit.
 *
 * <p>With the carry reconciliation switched on (see {@link LeaveCarryService}), a balance for the
 * current or a later year is read under its row lock, its carry and expiry are reconciled on every
 * read, and the read runs through {@link TransactionRetryTemplate} so a serialization abort is
 * retried rather than answered as a 500. With it off (the default) every path below behaves as it
 * did before the reconciliation existed.
 */
@Service
@Validated
public class LeaveBalanceService {

    private final LeaveBalanceRepository balanceRepository;
    private final LeavePolicyRepository policyRepository;
    private final LeaveTransactionRepository transactionRepository;
    private final EmployeeRepository employeeRepository;
    private final LeaveTransactionMapper leaveTransactionMapper;
    private final LeaveBalanceMapper leaveBalanceMapper;
    private final LeaveAccrualService leaveAccrualService;
    private final LeaveCarryService leaveCarryService;
    private final TransactionRetryTemplate retryTemplate;
    private final TransactionalWorkRunner workRunner;

    public LeaveBalanceService(
            LeaveBalanceRepository balanceRepository,
            LeavePolicyRepository policyRepository,
            LeaveTransactionRepository transactionRepository,
            EmployeeRepository employeeRepository,
            LeaveTransactionMapper leaveTransactionMapper,
            LeaveBalanceMapper leaveBalanceMapper,
            LeaveAccrualService leaveAccrualService,
            LeaveCarryService leaveCarryService,
            TransactionRetryTemplate retryTemplate,
            TransactionalWorkRunner workRunner) {
        this.balanceRepository = balanceRepository;
        this.policyRepository = policyRepository;
        this.transactionRepository = transactionRepository;
        this.employeeRepository = employeeRepository;
        this.leaveTransactionMapper = leaveTransactionMapper;
        this.leaveBalanceMapper = leaveBalanceMapper;
        this.leaveAccrualService = leaveAccrualService;
        this.leaveCarryService = leaveCarryService;
        this.retryTemplate = retryTemplate;
        this.workRunner = workRunner;
    }

    /**
     * Returns the balance for an employee, policy, and year, creating and recalculating it as needed.
     *
     * <p>Years before the employee joined return a transient zero balance with no row persisted.
     * Otherwise a missing row is initialized, and accrual is recomputed when a new month has passed.
     *
     * @param employeeId The employee's ID.
     * @param policyId The leave policy's ID.
     * @param year The calendar year of the balance.
     * @return The current balance.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     */
    public LeaveBalanceDto getOrCalculateBalance(Long employeeId, Long policyId, Integer year) {
        return inTransaction("LeaveBalanceService.getOrCalculateBalance",
                () -> loadBalance(employeeId, policyId, year));
    }

    private LeaveBalanceDto loadBalance(Long employeeId, Long policyId, Integer year) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(policyId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + policyId + " was not found in this organization"));

        // The list endpoints filter by the policy's "Applies To" and service rule; asking for one
        // policy by id used to bypass both and materialize a balance the employee can never draw
        // on. The same rule now answers here, so a maternity balance is never opened for a male
        // employee and the apply flow, which reads the balance through this, refuses too.
        LeavePolicyEligibility.require(employee, policy);

        if (isBeforeJoiningYear(employee, year)) {
            return leaveBalanceMapper.toDto(zeroBalance(employee, policy, year));
        }

        return leaveBalanceMapper.toDto(readBalance(employee, policy, year));
    }

    /**
     * Returns balances for every leave policy applicable to an employee in a given year.
     *
     * <p>Applicability is filtered by the employee's gender and service months, so only policies
     * the employee is eligible for are returned.
     *
     * @param employeeId The employee's ID.
     * @param year The calendar year of the balances.
     * @return One balance per applicable policy.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public List<LeaveBalanceDto> getAllBalancesForEmployee(Long employeeId, Integer year) {
        return inTransaction("LeaveBalanceService.getAllBalancesForEmployee",
                () -> loadAllBalances(employeeId, year));
    }

    private List<LeaveBalanceDto> loadAllBalances(Long employeeId, Integer year) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee));

        return policies.stream()
                .map(policy -> loadBalance(employeeId, policy.getId(), year))
                .collect(Collectors.toList());
    }

    /**
     * Builds a summary of an employee's balances for a year across all applicable policies.
     *
     * <p>Initializes and recalculates each policy's balance (pre-joining years contribute a
     * transient zero balance) and rolls the results into organization-wide totals for available,
     * used, and pending days.
     *
     * @param employeeId The employee's ID.
     * @param year The calendar year to summarize.
     * @return The per-policy balances and their totals.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public LeaveBalanceSummaryDto getBalanceSummary(Long employeeId, Integer year) {
        return inTransaction("LeaveBalanceService.getBalanceSummary",
                () -> loadBalanceSummary(employeeId, year));
    }

    private LeaveBalanceSummaryDto loadBalanceSummary(Long employeeId, Integer year) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        // Get applicable policies and ensure balances are initialized
        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee));

        // Initialize balances for all applicable policies (creates if not exists).
        // Pre-joining years return a transient zero balance — no row is persisted.
        List<LeaveBalance> balances = policies.stream()
                .map(policy -> {
                    if (isBeforeJoiningYear(employee, year)) {
                        return zeroBalance(employee, policy, year);
                    }
                    return readBalance(employee, policy, year);
                })
                .collect(java.util.stream.Collectors.toList());

        LeaveBalanceSummaryDto summary = new LeaveBalanceSummaryDto();
        summary.setEmployeeId(employeeId);
        summary.setEmployeeName(employee.getEmployeeName());
        summary.setYear(year);
        summary.setBalances(balances.stream().map(leaveBalanceMapper::toDto).collect(Collectors.toList()));
        // Rounded again after the sum: adding several rounded figures can still land on a
        // value the double type cannot hold exactly, and this total goes straight to a screen.
        summary.setTotalAvailable(LeaveDays.round(
                balances.stream().mapToDouble(LeaveBalance::getAvailableBalance).sum()));
        summary.setTotalUsed(LeaveDays.round(
                balances.stream().mapToDouble(LeaveBalance::getUsed).sum()));
        summary.setTotalPending(LeaveDays.round(
                balances.stream().mapToDouble(LeaveBalance::getPending).sum()));
        return summary;
    }

    /**
     * Forces a recalculation of accrual for one balance, initializing the row first if absent.
     *
     * @param employeeId The employee's ID.
     * @param policyId The leave policy's ID.
     * @param year The calendar year of the balance.
     * @return The recalculated balance.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     */
    public LeaveBalanceDto recalculateBalance(Long employeeId, Long policyId, Integer year) {
        return inTransaction("LeaveBalanceService.recalculateBalance",
                () -> rebuildBalance(employeeId, policyId, year));
    }

    private LeaveBalanceDto rebuildBalance(Long employeeId, Long policyId, Integer year) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(policyId,TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + policyId + " was not found in this organization"));

        LeaveBalance balance;
        if (leaveCarryService.appliesTo(year)) {
            balance = openLocked(employee, policy, year);
            leaveAccrualService.recalculate(balance);
            leaveCarryService.reconcile(balance);
        } else {
            balance = balanceRepository
                    .findByEmployeeIdAndLeavePolicyIdAndYear(employeeId, policyId, year)
                    .orElseGet(() -> initializeBalance(employee, policy, year));
            leaveAccrualService.recalculate(balance);
        }
        return leaveBalanceMapper.toDto(balance);
    }

    /**
     * Forces a rebuild of every balance the employee holds under an applicable policy for a year.
     *
     * <p>The difference from {@link #getAllBalancesForEmployee} is the guard, not the work. That
     * method recomputes a balance only when a month has turned since the row was last touched,
     * which keeps a read cheap; this one recomputes unconditionally, because a caller reaching for
     * a recalculation believes the stored figures are wrong and that is the case the guard skips.
     *
     * <p>What the rebuild reaches: {@code used} and {@code pending} are recomputed from the leave
     * requests themselves, the manual adjustments are folded back in from the ledger, and any
     * monthly accrual the balance is missing is posted. What it does not reach: an ACCRUAL
     * transaction already written for a month is taken as it stands, so a policy quota edited
     * mid-year or attendance backfilled afterwards leaves the months already accrued alone. The
     * opening balance carried forward from the previous year is rebuilt only while the carry
     * reconciliation is on, and only for the current or a later year ({@link LeaveCarryService}).
     *
     * <p>Years before the employee joined return transient zero balances and persist nothing, the
     * same way the read path treats them. Forcing a rebuild must not be the one route that creates
     * rows for years the employee was not employed in.
     *
     * @param employeeId The employee's ID.
     * @param year The calendar year of the balances.
     * @return One rebuilt balance per applicable policy.
     * @throws ResourceNotFoundException if the employee is not found in this organization.
     */
    public List<LeaveBalanceDto> recalculateBalances(Long employeeId, Integer year) {
        return inTransaction("LeaveBalanceService.recalculateBalances",
                () -> rebuildBalances(employeeId, year));
    }

    private List<LeaveBalanceDto> rebuildBalances(Long employeeId, Integer year) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(employeeId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + employeeId + " was not found in this organization"));

        List<LeavePolicy> policies = policyRepository.findApplicablePolicies(
                employee.getOrganization().getId(),
                employee.getGender(),
                calculateServiceMonths(employee));

        return policies.stream()
                .map(policy -> isBeforeJoiningYear(employee, year)
                        ? leaveBalanceMapper.toDto(zeroBalance(employee, policy, year))
                        : rebuildBalance(employeeId, policy.getId(), year))
                .collect(Collectors.toList());
    }

    /**
     * Applies a manual balance adjustment for the current year and records it in the ledger.
     *
     * <p>Locks the balance row so concurrent adjustments serialize. A positive day count increases
     * accrued days; a negative count increases used days. The change is captured as an
     * {@link LeaveTransaction} with the before and after balances and the supplied reason.
     *
     * @param dto The employee, policy, signed day count, reason, and adjusting user.
     * @return The recorded adjustment transaction.
     * @throws ResourceNotFoundException if the employee or policy is not found in this organization.
     */
    @Transactional
    public LeaveTransactionDto adjustBalance(LeaveBalanceAdjustmentDto dto) {
        Employee employee = employeeRepository.findByIdAndOrganizationId(dto.getEmployeeId(),TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Employee with ID " + dto.getEmployeeId() + " was not found in this organization"));

        LeavePolicy policy = policyRepository.findByIdAndOrganization_Id(dto.getLeavePolicyId(),TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave policy with ID " + dto.getLeavePolicyId() + " was not found in this organization"));

        int year = LocalDate.now().getYear();
        // Lock the balance row so concurrent adjustments serialize (read-modify-write
        // on accrued/used would otherwise lose updates and could overdraw).
        LeaveBalance balance;
        if (leaveCarryService.appliesTo(year)) {
            balance = openLocked(employee, policy, year);
            leaveCarryService.reconcile(balance);
        } else {
            balance = balanceRepository
                    .lockByEmployeeIdAndLeavePolicyIdAndYear(dto.getEmployeeId(), dto.getLeavePolicyId(), year)
                    .orElseGet(() -> initializeBalance(employee, policy, year));
        }

        double balanceBefore = balance.getAvailableBalance();
        double balanceAfter = LeaveDays.round(balanceBefore + dto.getDays());

        if (dto.getDays() > 0) {
            balance.setAccrued(LeaveDays.round(balance.getAccrued() + dto.getDays()));
        } else {
            balance.setUsed(LeaveDays.round(balance.getUsed() + Math.abs(dto.getDays())));
        }

        balance = balanceRepository.save(balance);

        LeaveTransaction transaction = new LeaveTransaction();
        transaction.setEmployee(employee);
        transaction.setOrganization(employee.getOrganization());
        transaction.setLeaveBalance(balance);
        transaction.setTransactionType(TransactionType.ADJUSTMENT);
        transaction.setDays(dto.getDays());
        transaction.setBalanceBefore(balanceBefore);
        transaction.setBalanceAfter(balanceAfter);
        transaction.setTransactionDate(LocalDate.now());
        transaction.setDescription(dto.getReason());
        transaction.setCreatedById(dto.getAdjustedById());

        LeaveTransaction saved = transactionRepository.save(transaction);
        return leaveTransactionMapper.toDto(saved);
    }

    /**
     * Lists an employee's leave ledger entries, newest first.
     *
     * @param employeeId The employee's ID.
     * @return The transaction history.
     */
    @Transactional(readOnly = true)
    public List<LeaveTransactionDto> getTransactionHistory(Long employeeId) {
        return transactionRepository.findByEmployeeIdOrderByCreatedAtDesc(employeeId)
                .stream()
                .map(leaveTransactionMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Lists the ledger entries tied to a single balance, newest first.
     *
     * @param balanceId The leave balance's ID.
     * @return The transactions for that balance.
     */
    @Transactional(readOnly = true)
    public List<LeaveTransactionDto> getTransactionsByBalance(Long balanceId) {
        return transactionRepository.findByLeaveBalanceIdOrderByCreatedAtDesc(balanceId)
                .stream()
                .map(leaveTransactionMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * The days a request starting on {@code start} may book under the balance read for its year:
     * the stored bookable figure, less carried credit that will have expired by the time the
     * request starts. See {@link LeaveCarryService#bookableFrom}.
     */
    public double bookableFrom(LeaveBalanceDto balance, Long employeeId, Long policyId,
                               LocalDate start, Long excludeRequestId) {
        return leaveCarryService.bookableFrom(balance, employeeId, policyId, start, excludeRequestId);
    }

    /**
     * Runs a read in a transaction. With the carry reconciliation on, the read may post carry and
     * expiry rows, so it goes through the retry template and a serialization abort starts it over;
     * inside a caller's transaction the template runs it once. With it off this is the plain
     * transaction the method's {@code @Transactional} used to open.
     */
    private <T> T inTransaction(String operation, Supplier<T> work) {
        return leaveCarryService.isEnabled()
                ? retryTemplate.execute(operation, work)
                : workRunner.runInTransaction(work);
    }

    /**
     * Loads (creating if absent) and refreshes one persisted balance for a read.
     *
     * <p>While the carry reconciliation applies to the year, the row is taken under its
     * pessimistic write lock before anything else touches it, so two first reads, or a read and an
     * approval, serialize instead of both posting the same CARRY_FORWARD or EXPIRY row; the
     * accrual check then runs under the lock too, and the carry and expiry are reconciled. Taking
     * the lock as the first access to the row matters on CockroachDB: a plain read followed by a
     * lock on a row another transaction has since written cannot be refreshed and aborts. Otherwise
     * this is the unlocked read the balance has always had.
     */
    private LeaveBalance readBalance(Employee employee, LeavePolicy policy, Integer year) {
        if (leaveCarryService.appliesTo(year)) {
            LeaveBalance balance = openLocked(employee, policy, year);
            if (needsRecalculation(balance, year)) {
                leaveAccrualService.recalculate(balance);
            }
            leaveCarryService.reconcile(balance);
            return balance;
        }
        LeaveBalance balance = balanceRepository
                .findByEmployeeIdAndLeavePolicyIdAndYear(employee.getId(), policy.getId(), year)
                .orElseGet(() -> initializeBalance(employee, policy, year));
        if (needsRecalculation(balance, year)) {
            leaveAccrualService.recalculate(balance);
        }
        return balance;
    }

    /**
     * The balance row under its pessimistic write lock, created first when absent. A created row
     * starts with every figure at zero: the carry reconciliation that follows computes the carry,
     * rather than the snapshot {@link #initializeBalance} takes. Two transactions creating the same
     * row both get past the insert; if CockroachDB cannot order the second after the first it
     * aborts it with a serialization failure, which {@link #inTransaction} retries.
     */
    private LeaveBalance openLocked(Employee employee, LeavePolicy policy, Integer year) {
        return balanceRepository
                .lockByEmployeeIdAndLeavePolicyIdAndYear(employee.getId(), policy.getId(), year)
                .orElseGet(() -> {
                    balanceRepository.insertIfAbsent(employee.getId(), policy.getId(),
                            employee.getOrganization() != null ? employee.getOrganization().getId() : null,
                            year);
                    return balanceRepository
                            .lockByEmployeeIdAndLeavePolicyIdAndYear(employee.getId(), policy.getId(), year)
                            .orElseThrow(() -> new IllegalStateException("Leave balance for employee "
                                    + employee.getId() + ", policy " + policy.getId() + " and year " + year
                                    + " was neither found nor created"));
                });
    }

    private boolean isBeforeJoiningYear(Employee employee, Integer year) {
        LocalDateTime joining = employee.getJoiningDate();
        return joining != null && year < joining.getYear();
    }

    private LeaveBalance zeroBalance(Employee employee, LeavePolicy policy, Integer year) {
        LeaveBalance balance = new LeaveBalance();
        balance.setEmployee(employee);
        balance.setOrganization(employee.getOrganization());
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(0.0);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCarryForwardFromPrevious(0.0);
        return balance;
    }

    private LeaveBalance initializeBalance(Employee employee, LeavePolicy policy, Integer year) {
        LeaveBalance balance = new LeaveBalance();
        balance.setEmployee(employee);
        balance.setOrganization(employee.getOrganization());
        balance.setLeavePolicy(policy);
        balance.setYear(year);
        balance.setOpeningBalance(0.0);
        balance.setAccrued(0.0);
        balance.setUsed(0.0);
        balance.setPending(0.0);
        balance.setCarryForwardFromPrevious(0.0);

        // Handle carry forward from previous year (only if employee joined before this year)
        LocalDateTime joiningDate = employee.getJoiningDate();
        if (joiningDate != null && year > joiningDate.getYear()) {
            processCarryForward(balance, year - 1);
        }

        return balanceRepository.save(balance);
    }

    private void processCarryForward(LeaveBalance balance, int previousYear) {
        LeavePolicy policy = balance.getLeavePolicy();

        balanceRepository.findByEmployeeIdAndLeavePolicyIdAndYear(
                        balance.getEmployee().getId(),
                        policy.getId(),
                        previousYear)
                .ifPresent(previousBalance -> {
                    double available = previousBalance.getAvailableBalance();
                    double carryForward = available;

                    if (policy.getCarryForwardLimit() != null) {
                        carryForward = Math.min(available, policy.getCarryForwardLimit());
                    }

                    if (carryForward > 0) {
                        balance.setCarryForwardFromPrevious(carryForward);
                        balance.setOpeningBalance(carryForward);

                        if (policy.getCarryForwardExpiryMonths() != null) {
                            balance.setCarryForwardExpiryDate(
                                    LocalDate.of(balance.getYear(), 1, 1)
                                            .plusMonths(policy.getCarryForwardExpiryMonths()));
                        }
                    }
                });
    }

    private boolean needsRecalculation(LeaveBalance balance, Integer year) {
        if (balance.getLastCalculatedAt() == null) {
            return true;
        }

        LocalDate now = LocalDate.now();
        if (now.getYear() != year) {
            return false;
        }

        int currentMonth = now.getMonthValue();
        Integer lastMonth = balance.getLastCalculationMonth();

        return lastMonth == null || lastMonth < currentMonth;
    }

    private int calculateServiceMonths(Employee employee) {
        LocalDateTime joiningDate = employee.getJoiningDate();
        if (joiningDate == null) {
            return 0;
        }
        return (int) java.time.temporal.ChronoUnit.MONTHS.between(
                joiningDate.toLocalDate(), LocalDate.now());
    }
}
