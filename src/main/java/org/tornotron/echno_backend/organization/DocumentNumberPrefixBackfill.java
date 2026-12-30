package org.tornotron.echno_backend.organization;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberPrefix;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.startup.StartupTask;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives every organization created before document number prefixes existed the default prefix
 * its name suggests, avoiding prefixes already in use where the name allows. Until it has run the
 * allocator derives the same default on the fly, so numbering works either way; storing it means
 * a later rename of the organization does not change the prefix on its next documents.
 *
 * <p>Runs on every boot and finds nothing to do once every organization has a prefix. Each
 * organization is its own transaction, and the update only fills a null, so an admin who set a
 * prefix in the meantime keeps it.
 */
@Component
@Order(DocumentNumberPrefixBackfill.ORDER)
@Slf4j
public class DocumentNumberPrefixBackfill implements StartupTask {

    public static final String NAME = "document-number-prefix-backfill";
    static final int ORDER = 610;

    private final JdbcTemplate jdbc;
    private final TransactionRetryTemplate transactions;

    public DocumentNumberPrefixBackfill(JdbcTemplate jdbc, TransactionRetryTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void run() {
        List<Map<String, Object>> missing = jdbc.queryForList(
                "SELECT id, organization_name FROM organization WHERE document_number_prefix IS NULL ORDER BY id");
        if (missing.isEmpty()) {
            return;
        }
        Set<String> taken = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT document_number_prefix FROM organization WHERE document_number_prefix IS NOT NULL",
                String.class));
        int filled = 0;
        for (Map<String, Object> row : missing) {
            long id = ((Number) row.get("id")).longValue();
            String prefix = DocumentNumberPrefix.deriveFrom((String) row.get("organization_name"), taken::contains);
            int updated = transactions.execute("DocumentNumberPrefixBackfill", () -> jdbc.update(
                    "UPDATE organization SET document_number_prefix = ? WHERE id = ? AND document_number_prefix IS NULL",
                    prefix, id));
            if (updated > 0) {
                taken.add(prefix);
                filled++;
            }
        }
        log.info("Gave {} organizations a default document number prefix", filled);
    }
}
