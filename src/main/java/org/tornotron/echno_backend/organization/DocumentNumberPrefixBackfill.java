package org.tornotron.echno_backend.organization;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.startup.StartupTask;

import java.util.List;
import java.util.Map;

/**
 * Gives every organization created before document number prefixes existed its default prefix.
 * It goes through {@link DocumentNumberAllocator#storeDefaultPrefix}, the same method the allocator
 * uses when it meets such an organization first, so whichever gets there first stores the prefix and
 * the other keeps it: an organization never issues numbers under two prefixes. Storing it here as
 * well means a later rename of the organization does not change the prefix of its next documents.
 *
 * <p>Runs on every boot and finds nothing to do once every organization has a prefix. Each
 * organization is its own transaction, and only a null is filled, so an admin who set a prefix in
 * the meantime keeps it.
 */
@Component
@Order(DocumentNumberPrefixBackfill.ORDER)
@Slf4j
public class DocumentNumberPrefixBackfill implements StartupTask {

    public static final String NAME = "document-number-prefix-backfill";
    static final int ORDER = 610;

    private final JdbcTemplate jdbc;
    private final TransactionRetryTemplate transactions;
    private final DocumentNumberAllocator allocator;

    public DocumentNumberPrefixBackfill(JdbcTemplate jdbc, TransactionRetryTemplate transactions,
                                        DocumentNumberAllocator allocator) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.allocator = allocator;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void run() {
        List<Map<String, Object>> missing = jdbc.queryForList(
                "SELECT id, organization_name FROM organization WHERE document_number_prefix IS NULL ORDER BY id");
        int filled = 0;
        for (Map<String, Object> row : missing) {
            long id = ((Number) row.get("id")).longValue();
            String name = (String) row.get("organization_name");
            transactions.execute("DocumentNumberPrefixBackfill", () -> allocator.storeDefaultPrefix(id, name));
            filled++;
        }
        if (filled > 0) {
            log.info("Gave {} organizations a default document number prefix", filled);
        }
    }
}
