package org.tornotron.echno_backend.finance.report.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.configuration.JpaAuditingConfig;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.ledger.JournalStatus;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.domain.JournalEntry;
import org.tornotron.echno_backend.finance.ledger.dtos.PostJournalRequest;
import org.tornotron.echno_backend.finance.ledger.dtos.ReverseJournalRequest;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapperImpl;
import org.tornotron.echno_backend.finance.ledger.service.JournalPostingService;
import org.tornotron.echno_backend.finance.report.dtos.BalanceSheetReport;
import org.tornotron.echno_backend.finance.report.dtos.ProfitAndLossReport;
import org.tornotron.echno_backend.finance.report.dtos.TrialBalanceReport;
import org.tornotron.echno_backend.finance.report.dtos.TrialBalanceRow;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Integration tests for the financial-report aggregation against a real CockroachDB.
 * The reports read POSTED and REVERSED journal activity with native SQL, so they only exercise
 * meaningfully over real rows. A two-entry fixture (a sale funded to cash, then an
 * expense paid from cash) drives all three reports so the normal-balance arithmetic,
 * the retained-earnings roll-up, and the balance checks are pinned end to end.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ReportService.class, JournalPostingService.class, JournalEntryMapperImpl.class,
        TenantEntityHelper.class, DocumentNumberAllocator.class, JpaAuditingConfig.class})
class ReportServiceIT extends AbstractIntegrationTest {

    @Autowired
    private ReportService reportService;

    @Autowired
    private JournalPostingService journalPostingService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager txManager;

    private Long orgId;
    private UUID cashId;      // ASSET  (debit-normal)
    private UUID revenueId;   // INCOME (credit-normal)
    private UUID expenseId;   // EXPENSE (debit-normal)

    // Today at the sites, the date reversals are posted on (#1109).
    private final LocalDate today = LocalDate.now(SiteClockConfiguration.defaultClock());

    // The tenant seed (org + accounts) is committed, not held in the test's rolled-back
    // transaction: the document number is drawn in its own transaction and only sees committed
    // rows. The journal entries themselves are posted inside the test transaction, which the
    // report queries read in the same transaction.
    @BeforeEach
    void seed() {
        TenantContext.clear();
        inCommittedTx(() -> {
            Organization org = persistOrganization("Report Org");
            Account cash = persistAccount(org, "1000", "Cash", AccountType.ASSET);
            Account revenue = persistAccount(org, "4000", "Revenue", AccountType.INCOME);
            Account expense = persistAccount(org, "5000", "Office Rent", AccountType.EXPENSE);
            entityManager.flush();
            orgId = org.getId();
            cashId = cash.getId();
            revenueId = revenue.getId();
            expenseId = expense.getId();
        });
        TenantContext.setCurrentOrgId(orgId);

        // Sale: cash +1000 against revenue. Expense: office rent 300 paid from cash.
        post(today, line(cashId, "1000", "0"), line(revenueId, "0", "1000"));
        post(today, line(expenseId, "300", "0"), line(cashId, "0", "300"));
        entityManager.flush();
    }

    @AfterEach
    void cleanup() {
        entityManager.unwrap(Session.class).disableFilter("orgFilter");
        TenantContext.clear();
        if (orgId == null) {
            return;
        }
        inCommittedTx(() -> {
            exec("DELETE FROM journal_entry_lines WHERE journal_entry_id IN "
                    + "(SELECT id FROM journal_entries WHERE organization_id = :org)");
            exec("DELETE FROM journal_entries WHERE organization_id = :org");
            exec("DELETE FROM document_number_sequence WHERE organization_id = :org");
            exec("DELETE FROM accounts WHERE organization_id = :org");
            exec("DELETE FROM organization WHERE id = :org");
        });
    }

    // --- Trial balance ----------------------------------------------------

    @Test
    void trialBalance_placesEachAccountOnItsNormalSideAndBalances() {
        TrialBalanceReport report = reportService.trailBalanceReport(today);

        assertThat(report.balanced()).isTrue();
        assertThat(report.totalDebit()).isEqualByComparingTo("1000");
        assertThat(report.totalCredit()).isEqualByComparingTo("1000");

        // Cash is debit-normal and net debit 700 (1000 in, 300 out) → debit column.
        TrialBalanceRow cash = row(report, "1000");
        assertThat(cash.debitBalance()).isEqualByComparingTo("700");
        assertThat(cash.creditBalance()).isEqualByComparingTo("0");

        // Revenue is credit-normal → credit column carries 1000.
        TrialBalanceRow revenue = row(report, "4000");
        assertThat(revenue.creditBalance()).isEqualByComparingTo("1000");
        assertThat(revenue.debitBalance()).isEqualByComparingTo("0");

        // Expense is debit-normal → debit column carries 300.
        TrialBalanceRow expense = row(report, "5000");
        assertThat(expense.debitBalance()).isEqualByComparingTo("300");
    }

    // --- Profit and loss --------------------------------------------------

    @Test
    void profitAndLoss_excludesEntriesOutsideTheReportingPeriod() {
        // A posting dated before the reporting window must not leak into the P&L. The
        // entry_date predicate sits on the journal_entries join while the amounts are
        // summed from journal_entry_lines, so without guarding the sum on a matched
        // entry the out-of-window line amounts would still count.
        post(today.minusDays(30), line(cashId, "800", "0"), line(revenueId, "0", "800"));

        ProfitAndLossReport report = reportService.profitAndLoss(today.minusDays(1), today);

        // Only the in-window seed activity counts; the older 800 of income is excluded.
        assertThat(report.totalIncome()).isEqualByComparingTo("1000");
        assertThat(report.totalExpense()).isEqualByComparingTo("300");
        assertThat(report.netProfit()).isEqualByComparingTo("700");
    }

    @Test
    void profitAndLoss_nettsIncomeAgainstExpenseForThePeriod() {
        ProfitAndLossReport report = reportService.profitAndLoss(today.minusDays(1), today);

        assertThat(report.totalIncome()).isEqualByComparingTo("1000");
        assertThat(report.totalExpense()).isEqualByComparingTo("300");
        assertThat(report.netProfit()).isEqualByComparingTo("700");
        assertThat(report.income()).hasSize(1);
        assertThat(report.expense()).hasSize(1);
    }

    @Test
    void profitAndLoss_endDateBeforeStartDate_isRejected() {
        assertThatExceptionOfType(IllegalArgumentException.class)
                .isThrownBy(() -> reportService.profitAndLoss(today, today.minusDays(5)));
    }

    // --- Balance sheet ----------------------------------------------------

    @Test
    void balanceSheet_flowsPeriodProfitIntoRetainedEarningsAndBalances() {
        BalanceSheetReport report = reportService.balanceSheet(today);

        // Only asset is cash at 700; the period profit of 700 becomes retained earnings,
        // so assets equal liabilities plus equity.
        assertThat(report.totalAssets()).isEqualByComparingTo("700");
        assertThat(report.retainedEarningsForPeriod()).isEqualByComparingTo("700");
        assertThat(report.totalEquity()).isEqualByComparingTo("700");
        assertThat(report.totalLiabilitiesAndEquity()).isEqualByComparingTo("700");
        assertThat(report.balanced()).isTrue();
    }

    @Test
    void reversalKeepsTheOriginalInHistoricalReportsAndNetsToZeroToday() {
        LocalDate before = today.minusMonths(1);
        BigDecimal tbBefore = reportService.trailBalanceReport(before).totalDebit();
        BigDecimal plBefore = reportService.profitAndLoss(before, before).netProfit();
        BigDecimal assetsBefore = reportService.balanceSheet(before).totalAssets();
        BigDecimal assetsToday = reportService.balanceSheet(today).totalAssets();
        BigDecimal plToDate = reportService.profitAndLoss(before, today).netProfit();

        var entry = journalPostingService.postInternal(new PostJournalRequest(before, "Prior sale", null,
                List.of(line(cashId, "100", "0"), line(revenueId, "0", "100"))), "MANUAL", null);
        journalPostingService.reverse(entry.getId(), new ReverseJournalRequest("cancel"));
        entityManager.flush();

        // As of the original's date the reversal has not happened yet, so the sale still shows.
        assertThat(reportService.trailBalanceReport(before).totalDebit())
                .isEqualByComparingTo(tbBefore.add(new BigDecimal("100")));
        assertThat(reportService.profitAndLoss(before, before).netProfit())
                .isEqualByComparingTo(plBefore.add(new BigDecimal("100")));
        assertThat(reportService.balanceSheet(before).totalAssets())
                .isEqualByComparingTo(assetsBefore.add(new BigDecimal("100")));
        // Once the reversal is in range the pair nets to zero.
        assertThat(reportService.balanceSheet(today).totalAssets()).isEqualByComparingTo(assetsToday);
        assertThat(reportService.profitAndLoss(before, today).netProfit()).isEqualByComparingTo(plToDate);
    }

    @Test
    void reversalInTheSamePeriodNetsToZeroInAllThreeReports() {
        TrialBalanceReport tbBefore = reportService.trailBalanceReport(today);
        ProfitAndLossReport plBefore = reportService.profitAndLoss(today.minusDays(1), today);
        BalanceSheetReport bsBefore = reportService.balanceSheet(today);

        // Original and reversal both fall today, inside every report's window.
        var entry = journalPostingService.postInternal(new PostJournalRequest(today, "Same-day sale", null,
                List.of(line(cashId, "250", "0"), line(revenueId, "0", "250"))), "MANUAL", null);
        journalPostingService.reverse(entry.getId(), new ReverseJournalRequest("Booked in error"));
        entityManager.flush();

        TrialBalanceReport tb = reportService.trailBalanceReport(today);
        assertThat(tb.totalDebit()).isEqualByComparingTo(tbBefore.totalDebit());
        assertThat(tb.totalCredit()).isEqualByComparingTo(tbBefore.totalCredit());
        assertThat(row(tb, "1000").debitBalance()).isEqualByComparingTo(row(tbBefore, "1000").debitBalance());
        assertThat(row(tb, "4000").creditBalance()).isEqualByComparingTo(row(tbBefore, "4000").creditBalance());
        assertThat(tb.balanced()).isTrue();

        ProfitAndLossReport pl = reportService.profitAndLoss(today.minusDays(1), today);
        assertThat(pl.totalIncome()).isEqualByComparingTo(plBefore.totalIncome());
        assertThat(pl.netProfit()).isEqualByComparingTo(plBefore.netProfit());

        BalanceSheetReport bs = reportService.balanceSheet(today);
        assertThat(bs.totalAssets()).isEqualByComparingTo(bsBefore.totalAssets());
        assertThat(bs.totalEquity()).isEqualByComparingTo(bsBefore.totalEquity());
        assertThat(bs.retainedEarningsForPeriod()).isEqualByComparingTo(bsBefore.retainedEarningsForPeriod());
        assertThat(bs.balanced()).isTrue();
    }

    @Test
    void draftEntriesStayOutOfAllThreeReports() {
        TrialBalanceReport tbBefore = reportService.trailBalanceReport(today);
        ProfitAndLossReport plBefore = reportService.profitAndLoss(today.minusDays(1), today);
        BalanceSheetReport bsBefore = reportService.balanceSheet(today);

        JournalEntry draft = journalPostingService.postInternal(new PostJournalRequest(today, "Draft sale", null,
                List.of(line(cashId, "400", "0"), line(revenueId, "0", "400"))), "MANUAL", null);
        draft.setStatus(JournalStatus.DRAFT);
        entityManager.flush();

        TrialBalanceReport tb = reportService.trailBalanceReport(today);
        assertThat(tb.totalDebit()).isEqualByComparingTo(tbBefore.totalDebit());
        assertThat(row(tb, "1000").debitBalance()).isEqualByComparingTo(row(tbBefore, "1000").debitBalance());

        ProfitAndLossReport pl = reportService.profitAndLoss(today.minusDays(1), today);
        assertThat(pl.totalIncome()).isEqualByComparingTo(plBefore.totalIncome());
        assertThat(pl.netProfit()).isEqualByComparingTo(plBefore.netProfit());

        BalanceSheetReport bs = reportService.balanceSheet(today);
        assertThat(bs.totalAssets()).isEqualByComparingTo(bsBefore.totalAssets());
        assertThat(bs.totalEquity()).isEqualByComparingTo(bsBefore.totalEquity());
        assertThat(bs.balanced()).isTrue();
    }

    @Test
    void displayedTotalsFootFromTheDisplayedSectionTotals() {
        Organization org = entityManager.getReference(Organization.class, orgId);
        Account payable = persistAccount(org, "2000", "Payable", AccountType.LIABILITY);
        Account capital = persistAccount(org, "3000", "Capital", AccountType.EQUITY);
        entityManager.flush();
        BalanceSheetReport baseline = reportService.balanceSheet(today);

        // Two half-paisa credits against one paisa of cash. Each section rounds half-up on its own.
        post(today, line(cashId, "0.01", "0"),
                line(payable.getId(), "0", "0.005"), line(capital.getId(), "0", "0.005"));
        entityManager.flush();

        BalanceSheetReport report = reportService.balanceSheet(today);
        assertThat(report.totalAssets())
                .isEqualByComparingTo(baseline.totalAssets().add(new BigDecimal("0.01")));
        assertThat(report.totalLiabilities())
                .isEqualByComparingTo(baseline.totalLiabilities().add(new BigDecimal("0.01")));
        assertThat(report.totalEquity())
                .isEqualByComparingTo(baseline.totalEquity().add(new BigDecimal("0.01")));
        // The bottom line is the sum of the two displayed totals, not the combined sum rounded
        // once, so it shows a paisa more than total assets ...
        assertThat(report.totalLiabilitiesAndEquity())
                .isEqualByComparingTo(report.totalLiabilities().add(report.totalEquity()))
                .isEqualByComparingTo(report.totalAssets().add(new BigDecimal("0.01")));
        // ... while the sheet still balances, because that check runs at ledger precision.
        assertThat(report.balanced()).isTrue();
    }

    @Test
    void priorEarningsAppearExactlyOnceWithOrWithoutAClosingEntry() {
        LocalDate april = LocalDate.of(today.getYear() - 1, 4, 1);
        LocalDate march = april.minusDays(1);
        post(march, line(cashId, "100", "0"), line(revenueId, "0", "100"));
        entityManager.flush();
        assertThat(reportService.balanceSheet(march).retainedEarningsForPeriod()).isEqualByComparingTo("100");
        var open = reportService.balanceSheet(april);
        assertThat(open.totalEquity()).isEqualByComparingTo("100");
        assertThat(open.retainedEarningsForPeriod()).isZero();
        assertThat(open.balanced()).isTrue();

        Account retained = persistAccount(entityManager.getReference(Organization.class, orgId),
                "3100", "Retained", AccountType.EQUITY);
        entityManager.flush();
        post(march, line(revenueId, "100", "0"), line(retained.getId(), "0", "100"));
        entityManager.flush();
        var closed = reportService.balanceSheet(april);
        assertThat(closed.totalEquity()).isEqualByComparingTo("100");
        assertThat(closed.balanced()).isTrue();
    }

    @Test
    void equityCombinesBothYearsBeforeRoundingToCents() {
        LocalDate april = LocalDate.of(today.getYear() - 1, 4, 1);
        post(april.minusDays(1), line(cashId, "0.0098", "0"), line(revenueId, "0", "0.0098"));
        post(april, line(expenseId, "0.0049", "0"), line(cashId, "0", "0.0049"));
        entityManager.flush();

        var report = reportService.balanceSheet(april);
        assertThat(report.totalAssets()).isZero();
        assertThat(report.totalEquity()).isZero();
        assertThat(report.totalLiabilitiesAndEquity()).isZero();
        assertThat(report.balanced()).isTrue();
    }

    // --- Helpers ----------------------------------------------------------

    private TrialBalanceRow row(TrialBalanceReport report, String code) {
        return report.rows().stream()
                .filter(r -> r.accountCode().equals(code))
                .findFirst().orElseThrow(() -> new AssertionError("no trial-balance row for account " + code));
    }

    private void post(LocalDate date, PostJournalRequest.LineRequest... lines) {
        journalPostingService.postInternal(
                new PostJournalRequest(date, "Report fixture", null, List.of(lines)), "MANUAL", null);
    }

    private PostJournalRequest.LineRequest line(UUID accountId, String debit, String credit) {
        return new PostJournalRequest.LineRequest(accountId, new BigDecimal(debit), new BigDecimal(credit), null);
    }

    private Organization persistOrganization(String name) {
        Organization org = new Organization();
        org.setOrganizationName(name);
        org.setOrganizationAddress(name + " address");
        org.setOrganizationEmail(name.replace(" ", "").toLowerCase() + "@example.test");
        org.setOrganizationPhone("0000000000");
        entityManager.persist(org);
        return org;
    }

    private Account persistAccount(Organization org, String code, String name, AccountType type) {
        Account account = new Account();
        account.setCode(code);
        account.setName(name);
        account.setType(type);
        account.setParent(null);
        account.setActive(true);
        account.setOrganization(org);
        entityManager.persist(account);
        return account;
    }

    private void exec(String sql) {
        entityManager.createNativeQuery(sql).setParameter("org", orgId).executeUpdate();
    }

    private void inCommittedTx(Runnable work) {
        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> work.run());
    }
}
