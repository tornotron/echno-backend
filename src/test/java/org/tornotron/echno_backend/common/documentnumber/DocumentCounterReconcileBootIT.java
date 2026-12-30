package org.tornotron.echno_backend.common.documentnumber;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The counter reconcile as it runs in the application: switched on, at context start, after
 * Liquibase. A journal entry issued before the start sits above its organization's counter (as
 * after a partial restore); by the time the context is up, and so before the application could
 * have served a request, the counter has been raised to it.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DocumentCounterReconcile.class, TransactionRetryTemplate.class, TransactionalWorkRunner.class,
        SimpleMeterRegistry.class, DocumentCounterReconcileBootIT.IssuedBeforeStart.class})
@TestPropertySource(properties = "echno.document-counter-reconcile.enabled=true")
class DocumentCounterReconcileBootIT extends AbstractIntegrationTest {

    @Autowired
    private IssuedNumbers issued;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aCounterBehindTheIssuedNumbersIsRaisedWhenTheApplicationStarts() {
        Long counter = jdbc.queryForObject(
                "SELECT last_allocated FROM document_counter WHERE organization_id = ? "
                        + "AND document_type = 'JOURNAL_ENTRY'", Long.class, issued.organizationId);

        assertThat(counter).isEqualTo(57L);
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM journal_entries WHERE organization_id = ?", issued.organizationId);
        jdbc.update("DELETE FROM document_counter WHERE organization_id = ?", issued.organizationId);
        jdbc.update("DELETE FROM organization WHERE id = ?", issued.organizationId);
    }

    /**
     * Writes the issued entry and the lagging counter while the context starts: after Liquibase,
     * which it depends on, and before the reconcile, which runs once every singleton exists.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class IssuedBeforeStart {

        @Bean
        @DependsOn("liquibase")
        IssuedNumbers issuedNumbers(JdbcTemplate jdbc) {
            return new IssuedNumbers(jdbc);
        }
    }

    static final class IssuedNumbers {

        final long organizationId;

        IssuedNumbers(JdbcTemplate jdbc) {
            String prefix = "B" + ThreadLocalRandom.current().nextInt(1000, 10000);
            organizationId = jdbc.queryForObject("INSERT INTO organization (organization_name, "
                    + "organization_address, organization_email, organization_phone, document_number_prefix) "
                    + "VALUES ('Reconcile Boot Co', 'Chennai', ?, '0000000000', ?) RETURNING id", Long.class,
                    "reconcile-boot-" + UUID.randomUUID() + "@example.test", prefix);
            jdbc.update("INSERT INTO journal_entries (entry_number, entry_date, description, status, organization_id) "
                    + "VALUES (?, DATE '2026-12-30', 'Issued before the start', 'POSTED', ?)",
                    prefix + "-JE-0057/2026", organizationId);
            jdbc.update("INSERT INTO document_counter (organization_id, document_type, last_allocated, "
                    + "created_at, updated_at) VALUES (?, 'JOURNAL_ENTRY', 3, current_timestamp, current_timestamp)",
                    organizationId);
        }
    }
}
