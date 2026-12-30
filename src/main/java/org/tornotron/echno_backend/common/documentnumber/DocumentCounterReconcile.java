package org.tornotron.echno_backend.common.documentnumber;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;

import java.util.List;

/**
 * Raises every running counter to the highest number already issued, on every start, before the
 * application takes a request. Changeset 160 does this once at upgrade; this covers what can happen
 * after it: during a rolling update the previous image keeps drawing from
 * {@code document_number_sequence} and printing the earlier shape until it stops, and after an
 * image-only rollback and a redeploy the previous image's numbers sit above the counters. Either way
 * the counter would otherwise hand out a sequence already used.
 *
 * <p>It runs once every singleton exists, which is after Liquibase and before the web server opens
 * its port, so no request can draw a number before it finishes. Each statement is upward only and
 * idempotent, in a transaction of its own that restarts on a serialization abort, so several replicas
 * starting together are safe without a lock. A statement that fails is logged and the rest still run;
 * the start is never stopped, since a counter left where it was is no worse than before this ran.
 *
 * <p>The cost is one grouped scan per numbered table. It cannot close the window in which the
 * previous image is still drawing after this has run; that window ends when the rollout does.
 * {@code echno.document-counter-reconcile.enabled=false} turns it off, which the test suite does so
 * that a context starting up does not write to a database other tests are using.
 */
@Component
@ConditionalOnProperty(name = "echno.document-counter-reconcile.enabled", havingValue = "true", matchIfMissing = true)
@Slf4j
public class DocumentCounterReconcile implements SmartInitializingSingleton {

    private final JdbcTemplate jdbc;
    private final TransactionRetryTemplate transactions;
    private final List<String> statements;

    // The constructor Spring uses: with a second one for tests, it has to be named.
    @Autowired
    public DocumentCounterReconcile(JdbcTemplate jdbc, TransactionRetryTemplate transactions) {
        this(jdbc, transactions, DocumentCounterSources.statements());
    }

    DocumentCounterReconcile(JdbcTemplate jdbc, TransactionRetryTemplate transactions, List<String> statements) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.statements = statements;
    }

    @Override
    public void afterSingletonsInstantiated() {
        run();
    }

    /**
     * Runs every statement, each on its own.
     *
     * @return how many statements failed.
     */
    public int run() {
        boolean declaredHere = !TenantContext.isUnscopedDeclared();
        if (declaredHere) {
            TenantContext.declareUnscoped("The document counter reconcile works across every organization at start");
        }
        try {
            return runStatements();
        } finally {
            if (declaredHere) {
                TenantContext.clearUnscoped();
            }
        }
    }

    private int runStatements() {
        int failed = 0;
        for (int i = 0; i < statements.size(); i++) {
            String statement = statements.get(i);
            try {
                transactions.execute("DocumentCounterReconcile", () -> jdbc.update(statement));
            } catch (RuntimeException e) {
                failed++;
                log.error("Document counter reconcile statement {} of {} failed; its counter was left as it was",
                        i + 1, statements.size(), e);
            }
        }
        if (failed == 0) {
            log.info("Document counters reconciled with the numbers already issued");
        }
        return failed;
    }
}
