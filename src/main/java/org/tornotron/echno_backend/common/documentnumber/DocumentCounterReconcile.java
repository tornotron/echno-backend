package org.tornotron.echno_backend.common.documentnumber;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.startup.StartupTask;

/**
 * Raises every running counter to the highest number already issued, on every start. Changeset 160
 * does this once at upgrade; this covers what can happen after it: during a rolling update the
 * previous image keeps drawing from {@code document_number_sequence} and printing the earlier shape
 * until it stops, and after an image-only rollback and a redeploy the previous image's numbers sit
 * above the counters. Either way the counter would otherwise hand out a sequence already used.
 *
 * <p>Upward only and idempotent, so it is safe on several replicas at once (the startup task lock
 * also runs it on one replica at a time) and while numbers are being drawn. The cost is one grouped
 * scan per numbered table, each statement its own transaction. It runs first among the startup tasks.
 * It cannot close the window in which the previous image is still drawing after this has run; that
 * window ends when the rollout does.
 */
@Component
@Order(DocumentCounterReconcile.ORDER)
@Slf4j
public class DocumentCounterReconcile implements StartupTask {

    public static final String NAME = "document-counter-reconcile";
    static final int ORDER = 50;

    private final JdbcTemplate jdbc;
    private final TransactionRetryTemplate transactions;

    public DocumentCounterReconcile(JdbcTemplate jdbc, TransactionRetryTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void run() {
        for (String statement : DocumentCounterSources.statements()) {
            transactions.execute("DocumentCounterReconcile", () -> jdbc.update(statement));
        }
        log.debug("Document counters reconciled with the numbers already issued");
    }
}
