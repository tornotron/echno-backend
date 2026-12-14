package org.tornotron.echno_backend.finance.report.service;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.configuration.MoneyUtils;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.report.dtos.BalanceSheetReport;
import org.tornotron.echno_backend.finance.report.dtos.ProfitAndLossReport;
import org.tornotron.echno_backend.finance.report.dtos.TrialBalanceRow;
import org.tornotron.echno_backend.finance.report.dtos.TrialBalanceReport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the standard financial statements from posted ledger activity: trial balance,
 * profit and loss, and balance sheet.
 *
 * <p>Reports include posted lines and subsequently reversed originals. Native SQL
 * bypasses the Hibernate {@code orgFilter}, so every query scopes to the current
 * organization explicitly, and when there is no tenant context (a global admin) the org predicate is
 * dropped so all organizations are included. Net balances are folded into the debit or credit column
 * according to each account type's normal side. The trial balance and balance sheet also flag whether
 * they balance, logging an error if they do not.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportService {

    private final EntityManager em;


    /**
     * Builds the trial balance as of a date: every account with activity, its net balance placed on
     * its normal side, and the debit and credit column totals.
     *
     * <p>Only accounts whose debit or credit total is non-zero are listed. Balanced debit and credit
     * totals confirm the ledger is internally consistent; an imbalance is flagged and logged.
     *
     * @param asOfDate Include posted entries dated on or before this date.
     * @return The trial balance report with rows, totals, and a balanced flag.
     */
    @Transactional(readOnly = true)
    public TrialBalanceReport trailBalanceReport(LocalDate asOfDate) {
        // Native SQL bypasses the Hibernate orgFilter, so scope by organization explicitly.
        Long orgId = TenantContext.getCurrentOrgId();
        String sql = """
                SELECT a.code, a.name, a.type,
                                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.debit ELSE 0 END), 0)  AS total_debit,
                                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.credit ELSE 0 END), 0) AS total_credit
                            FROM accounts a
                            LEFT JOIN journal_entry_lines l ON l.account_id = a.id
                            LEFT JOIN journal_entries je    ON je.id = l.journal_entry_id
                                  AND je.status IN ('POSTED', 'REVERSED')
                                  AND je.entry_date <= :asOf
                """
                + jeOrgJoin(orgId)
                + acctOrgWhere(orgId)
                + """
                            GROUP BY a.code, a.name, a.type
                            HAVING COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.debit ELSE 0 END), 0) <> 0
                                OR COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.credit ELSE 0 END), 0) <> 0
                            ORDER BY a.code
                """;

        var query = em.createNativeQuery(sql).setParameter("asOf", asOfDate);
        if (orgId != null) query.setParameter("orgId", orgId);

        @SuppressWarnings("unchecked")
        List<Object[]> raw = query.getResultList();

        List<TrialBalanceRow> rows = new ArrayList<>();
        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;

        for (Object[] r : raw) {
            String code = (String) r[0];
            String name = (String) r[1];
            AccountType type = AccountType.valueOf((String) r[2]);
            BigDecimal td = toBig(r[3]);
            BigDecimal tc = toBig(r[4]);

            BigDecimal net = td.subtract(tc);
            BigDecimal dr = BigDecimal.ZERO;
            BigDecimal cr = BigDecimal.ZERO;
            if(type.isDebitNormal()) {
                if(net.signum() >= 0) dr = net; else cr = net.negate();
            } else {
                if(net.signum() <= 0) cr = net.negate(); else dr = net;
            }

            totalDebit = totalDebit.add(dr);
            totalCredit = totalCredit.add(cr);

            rows.add(new TrialBalanceRow(code, name, type,
                    MoneyUtils.forDisplay(td), MoneyUtils.forDisplay(tc),
                    MoneyUtils.forDisplay(dr), MoneyUtils.forDisplay(cr)));
        }

        totalDebit = MoneyUtils.forDisplay(totalDebit);
        totalCredit = MoneyUtils.forDisplay(totalCredit);
        boolean balanced = totalDebit.compareTo(totalCredit)==0;

        if(!balanced) {
            log.error("TRAIL BALANCE DOES NOT BALANCE as of {}: dr={} cr={}",
                    asOfDate, totalDebit, totalCredit);
        }

        return new TrialBalanceReport(asOfDate, rows, totalDebit, totalCredit, balanced);
    }

    /**
     * Builds the profit and loss statement for a date range: income and expense lines with their
     * balances, the two totals, and the net profit.
     *
     * <p>Only INCOME and EXPENSE accounts are considered. Income is credit-normal (credits minus
     * debits), expense is debit-normal (debits minus credits), and accounts with a zero balance are
     * omitted. Net profit is total income minus total expense.
     *
     * @param fromDate Start of the period (inclusive).
     * @param toDate End of the period (inclusive).
     * @return The profit and loss report.
     * @throws IllegalArgumentException if the end date is before the start date.
     */
    @Transactional(readOnly = true)
    public ProfitAndLossReport profitAndLoss(LocalDate fromDate, LocalDate toDate) {
        if(toDate.isBefore(fromDate)) {
            throw new IllegalArgumentException("The end date (" + toDate + ") cannot be before the start date (" + fromDate + ")");
        }

        // Native SQL bypasses the Hibernate orgFilter, so scope by organization explicitly.
        Long orgId = TenantContext.getCurrentOrgId();
        String sql = """
                SELECT a.code, a.name, a.type,
                                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.debit ELSE 0 END), 0)  AS total_debit,
                                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.credit ELSE 0 END), 0) AS total_credit
                            FROM accounts a
                            LEFT JOIN journal_entry_lines l ON l.account_id = a.id
                            LEFT JOIN journal_entries je    ON je.id = l.journal_entry_id
                                  AND je.status IN ('POSTED', 'REVERSED')
                                  AND je.entry_date BETWEEN :from AND :to
                """
                + jeOrgJoin(orgId)
                + """
                            WHERE a.type IN ('INCOME', 'EXPENSE')
                """
                + acctOrgAnd(orgId)
                + """
                            GROUP BY a.code, a.name, a.type
                            ORDER BY a.code
              """;

        var query = em.createNativeQuery(sql)
                .setParameter("from", fromDate)
                .setParameter("to", toDate);
        if (orgId != null) query.setParameter("orgId", orgId);

        @SuppressWarnings("unchecked")
        List<Object[]> raw = query.getResultList();

        List<ProfitAndLossReport.AccountLine> income = new ArrayList<>();
        List<ProfitAndLossReport.AccountLine> expense = new ArrayList<>();
        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;

        for(Object[] r : raw) {
            String code = (String) r[0];
            String name = (String) r[1];
            AccountType type = AccountType.valueOf((String) r[2]);
            BigDecimal td = toBig(r[3]);
            BigDecimal tc = toBig(r[4]);

            if(type == AccountType.INCOME) {
                BigDecimal balance = tc.subtract(td);
                if(balance.signum() != 0) {
                    income.add(new ProfitAndLossReport.AccountLine(
                            code, name, MoneyUtils.forDisplay(balance)));
                    totalIncome = totalIncome.add(balance);
                }
            } else  {
                BigDecimal balance = td.subtract(tc);
                if(balance.signum() != 0) {
                    expense.add(new ProfitAndLossReport.AccountLine(
                            code, name, MoneyUtils.forDisplay(balance)));
                    totalExpense = totalExpense.add(balance);
                }
            }
        }

        BigDecimal netProfit = MoneyUtils.forDisplay(totalIncome.subtract(totalExpense));
        return new ProfitAndLossReport(
                fromDate,
                toDate,
                income,
                MoneyUtils.forDisplay(totalIncome),
                expense,
                MoneyUtils.forDisplay(totalExpense),
                netProfit
        );

    }

    /**
     * Builds the balance sheet as of a date: asset, liability, and equity lines with their totals.
     *
     * <p>Assets are debit-normal (debits minus credits); liabilities and equity are credit-normal.
     * POSTED and REVERSED entries both count, so a reversed entry and its reversal net to zero.
     *
     * <p>Income and expense accounts are read in the same query and contribute two equity lines,
     * because the ledger has no year-end close that moves profit into an equity account:
     * <ul>
     *   <li><b>Unclosed prior earnings</b> (code RE-PRIOR): the net of income less expense dated
     *       before the start of the current financial year (1 April). It appears only when non-zero.
     *       If a closing entry has already moved that profit to an equity account, the closing
     *       entry's own income and expense lines cancel it here, so it is not counted twice.</li>
     *   <li><b>Retained Earnings (Current Period)</b> (code RE-CURR): the net of income less
     *       expense dated from the start of the current financial year to {@code asOfDate}. This
     *       is also returned as {@code retainedEarningsForPeriod}.</li>
     * </ul>
     * Because every income and expense balance lands in one of the two lines, total assets equal
     * liabilities plus equity by construction whenever every posted entry balances.
     *
     * <p>Rounding rule for the displayed totals. Every account balance and section sum is kept at
     * ledger precision (four places) and rounded half-up to two places once, when it is shown:
     * {@code totalAssets}, {@code totalLiabilities} and {@code totalEquity} are each the
     * ledger-precision sum of their section, rounded. {@code totalLiabilitiesAndEquity} is the sum
     * of the two displayed totals, {@code totalLiabilities + totalEquity}, so the figures on the
     * screen add up. {@code balanced} is decided at ledger precision, not on the displayed figures,
     * so when sub-paisa amounts round in different directions the displayed total assets and
     * displayed liabilities plus equity can differ by up to 0.01 while {@code balanced} is true.
     * For example a liability of 0.005 and equity of 0.005 against assets of 0.01 show 0.01 + 0.01
     * = 0.02 against total assets of 0.01, and the sheet is balanced.
     *
     * @param asOfDate Include posted entries dated on or before this date.
     * @return The balance sheet report with sections, totals, retained earnings, and a balanced flag.
     */
    @Transactional(readOnly = true)
    public BalanceSheetReport balanceSheet(LocalDate asOfDate) {
        // Native SQL bypasses the Hibernate orgFilter, so scope by organization explicitly.
        Long orgId = TenantContext.getCurrentOrgId();
        String sql = """
            SELECT a.code, a.name, a.type,
                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.debit ELSE 0 END), 0)  AS total_debit,
                   COALESCE(SUM(CASE WHEN je.id IS NOT NULL THEN l.credit ELSE 0 END), 0) AS total_credit,
                   COALESCE(SUM(CASE WHEN je.entry_date >= :fyStart
                                     THEN l.credit - l.debit ELSE 0 END), 0) AS current_net
            FROM accounts a
            LEFT JOIN journal_entry_lines l ON l.account_id = a.id
            LEFT JOIN journal_entries je    ON je.id = l.journal_entry_id
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.entry_date <= :asOf
            """
                + jeOrgJoin(orgId)
                + """
            WHERE a.type IN ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE')
            """
                + acctOrgAnd(orgId)
                + """
            GROUP BY a.code, a.name, a.type
            ORDER BY a.code
            """;

        LocalDate fyStart = currentFyStart(asOfDate);
        var query = em.createNativeQuery(sql).setParameter("asOf", asOfDate)
                .setParameter("fyStart", fyStart);
        if (orgId != null) query.setParameter("orgId", orgId);

        @SuppressWarnings("unchecked")
        List<Object[]> raw = query.getResultList();

        List<BalanceSheetReport.AccountLine> assets = new ArrayList<>();
        List<BalanceSheetReport.AccountLine> liabilities = new ArrayList<>();
        List<BalanceSheetReport.AccountLine> equity = new ArrayList<>();
        BigDecimal totalAssets = BigDecimal.ZERO;
        BigDecimal totalLiabilities = BigDecimal.ZERO;
        BigDecimal totalEquity = BigDecimal.ZERO;
        BigDecimal unclosed = BigDecimal.ZERO;
        BigDecimal currentEarnings = BigDecimal.ZERO;

        for (Object[] r : raw) {
            String code = (String) r[0];
            String name = (String) r[1];
            AccountType type = AccountType.valueOf((String) r[2]);
            BigDecimal td = toBig(r[3]);
            BigDecimal tc = toBig(r[4]);

            switch (type) {
                case ASSET -> {
                    BigDecimal balance = td.subtract(tc);
                    if (balance.signum() != 0) {
                        assets.add(new BalanceSheetReport.AccountLine(
                                code, name, MoneyUtils.forDisplay(balance)));
                        totalAssets = totalAssets.add(balance);
                    }
                }
                case LIABILITY -> {
                    BigDecimal balance = tc.subtract(td);
                    if (balance.signum() != 0) {
                        liabilities.add(new BalanceSheetReport.AccountLine(
                                code, name, MoneyUtils.forDisplay(balance)));
                        totalLiabilities = totalLiabilities.add(balance);
                    }
                }
                case EQUITY -> {
                    BigDecimal balance = tc.subtract(td);
                    if (balance.signum() != 0) {
                        equity.add(new BalanceSheetReport.AccountLine(
                                code, name, MoneyUtils.forDisplay(balance)));
                        totalEquity = totalEquity.add(balance);
                    }
                }
                // Closing entries already transferred to equity cancel their own income/expense balances.
                case INCOME, EXPENSE -> {
                    BigDecimal current = toBig(r[5]);
                    currentEarnings = currentEarnings.add(current);
                    unclosed = unclosed.add(tc).subtract(td).subtract(current);
                }
            }
        }

        if (unclosed.signum() != 0) {
            totalEquity = totalEquity.add(unclosed);
            equity.add(new BalanceSheetReport.AccountLine(
                    "RE-PRIOR", "Unclosed prior earnings", MoneyUtils.forDisplay(unclosed)));
        }

        // Keep ledger precision until both periods have contributed to equity.
        totalEquity = totalEquity.add(currentEarnings);
        BigDecimal retained = MoneyUtils.forDisplay(currentEarnings);
        if (retained.signum() != 0) {
            equity.add(new BalanceSheetReport.AccountLine(
                    "RE-CURR", "Retained Earnings (Current Period)", retained));
        }

        BigDecimal totalAssetsDisplay = MoneyUtils.forDisplay(totalAssets);
        BigDecimal totalLiabDisplay   = MoneyUtils.forDisplay(totalLiabilities);
        BigDecimal totalEquityDisplay = MoneyUtils.forDisplay(totalEquity);
        // Foot the displayed figures: the bottom line is what the two displayed totals add up to.
        // The balance check stays at ledger precision; see the rounding rule in the Javadoc.
        BigDecimal totalLE = totalLiabDisplay.add(totalEquityDisplay);
        boolean balanced = totalAssets.compareTo(totalLiabilities.add(totalEquity)) == 0;

        if (!balanced) {
            log.error("BALANCE SHEET DOES NOT BALANCE as of {}: assets={} liab+equity={}",
                    asOfDate, totalAssets, totalLiabilities.add(totalEquity));
        }

        return new BalanceSheetReport(
                asOfDate,
                assets,      totalAssetsDisplay,
                liabilities, totalLiabDisplay,
                equity,      totalEquityDisplay,
                retained,
                totalLE,
                balanced
        );
    }









    /**
     * Org predicate for the {@code journal_entries} table, emitted inside the LEFT JOIN ON
     * clause so outer-join semantics are preserved (accounts with no activity still appear).
     * Empty when there is no tenant context (e.g. a global admin viewing all organizations).
     */
    private static String jeOrgJoin(Long orgId) {
        return orgId != null ? "      AND je.organization_id = :orgId\n" : "";
    }

    /** Org predicate for the {@code accounts} table as a fresh WHERE (query has none of its own). */
    private static String acctOrgWhere(Long orgId) {
        return orgId != null ? "            WHERE a.organization_id = :orgId\n" : "";
    }

    /** Org predicate for the {@code accounts} table appended to an existing WHERE clause. */
    private static String acctOrgAnd(Long orgId) {
        return orgId != null ? "            AND a.organization_id = :orgId\n" : "";
    }

    private static BigDecimal toBig(Object o) {
        return switch (o) {
            case null -> BigDecimal.ZERO;
            case BigDecimal b -> b;
            case Number n -> BigDecimal.valueOf(n.doubleValue());
            default -> new BigDecimal(o.toString());
        };
    }

    private static LocalDate currentFyStart(LocalDate d) {
        if (d.getMonthValue() >= 4) {
            return LocalDate.of(d.getYear(),4 , 1);
        }
        return LocalDate.of(d.getYear() -1, 4, 1);
    }
}
