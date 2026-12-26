package org.tornotron.echno_backend.finance.ledger.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.finance.ledger.AccountType;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.domain.JournalEntry;
import org.tornotron.echno_backend.finance.ledger.domain.JournalEntryLine;
import org.tornotron.echno_backend.finance.ledger.repositories.AccountRepository;
import org.tornotron.echno_backend.finance.ledger.repositories.JournalEntryRepository;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The two ledger exports write text a user typed so that a spreadsheet will not run it. */
class LedgerCsvExportTest {

    private static Account account(String code, String name) {
        Account account = new Account();
        account.setCode(code);
        account.setName(name);
        account.setType(AccountType.values()[0]);
        return account;
    }

    @Test
    void theChartOfAccountsExportGuardsNames() {
        AccountRepository repo = mock(AccountRepository.class);
        when(repo.findAll(Sort.by("code"))).thenReturn(List.of(account("1000", "=1+1")));

        String csv = new AccountCsvService(repo, mock(TenantEntityHelper.class)).exportCsv();

        assertThat(csv).contains("1000,'=1+1,");
    }

    @Test
    void theJournalExportGuardsNarrationAndKeepsNegativeAmountsNumeric() {
        JournalEntryLine line = new JournalEntryLine();
        line.setAccount(account("1000", "Cash"));
        line.setDebit(new BigDecimal("-25.50"));
        line.setCredit(BigDecimal.ZERO);
        line.setNarration("@SUM(A1)");
        JournalEntry entry = new JournalEntry();
        entry.setEntryNumber("JE-1");
        entry.getLines().add(line);
        JournalEntryRepository repo = mock(JournalEntryRepository.class);
        when(repo.findForExport(null, null)).thenReturn(List.of(entry));

        String csv = new JournalCsvService(repo).exportCsv(null, null);

        assertThat(csv).contains("1000,Cash,-25.50,0,'@SUM(A1),");
    }
}
