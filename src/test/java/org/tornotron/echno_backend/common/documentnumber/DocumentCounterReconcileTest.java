package org.tornotron.echno_backend.common.documentnumber;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The start-up reconcile runs every statement even when one fails, and never stops the start.
 */
@ExtendWith(MockitoExtension.class)
class DocumentCounterReconcileTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private TransactionRetryTemplate transactions;

    @Test
    void aFailingStatementIsLoggedAndTheRestStillRun() {
        when(transactions.execute(anyString(), any(Supplier.class)))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
        when(jdbc.update("first")).thenReturn(1);
        when(jdbc.update("second")).thenThrow(new DataIntegrityViolationException("bad row"));
        when(jdbc.update("third")).thenReturn(1);

        DocumentCounterReconcile reconcile =
                new DocumentCounterReconcile(jdbc, transactions, List.of("first", "second", "third"));

        assertThat(reconcile.run()).isEqualTo(1);
        verify(jdbc).update("first");
        verify(jdbc).update("third");
    }

    @Test
    void itRunsBeforeTheApplicationServes_asWorkOfNoOrganization() {
        List<Boolean> unscopedWhileRunning = new ArrayList<>();
        when(transactions.execute(anyString(), any(Supplier.class))).thenAnswer(invocation -> {
            unscopedWhileRunning.add(TenantContext.isUnscopedDeclared());
            return ((Supplier<?>) invocation.getArgument(1)).get();
        });

        new DocumentCounterReconcile(jdbc, transactions, List.of("only")).afterSingletonsInstantiated();

        verify(jdbc).update("only");
        assertThat(unscopedWhileRunning).containsExactly(true);
        assertThat(TenantContext.isUnscopedDeclared()).isFalse();
    }

    @Test
    void everyDocumentTypeHasAStatement() {
        List<String> statements = DocumentCounterSources.statements();
        for (DocumentNumberType type : DocumentNumberType.values()) {
            assertThat(statements).as(type.name()).anyMatch(statement -> statement.contains("'" + type.name() + "'"));
        }
    }
}
