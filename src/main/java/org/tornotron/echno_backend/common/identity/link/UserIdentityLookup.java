package org.tornotron.echno_backend.common.identity.link;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityTokenMapper;
import org.tornotron.echno_backend.user.User;

/**
 * Finds the Echno user behind a provider's account, and the account behind an Echno user. Both are
 * plain reads, so they work with no tenant in place, which is where a token is first looked at.
 *
 * <p>{@code user_identity} is the only place an account is recorded. The fallback to
 * {@code users_table.keycloak_id} went once the backfill had run on every environment (build plan
 * step 33).
 */
@Component
public class UserIdentityLookup {

    private final JdbcTemplate jdbc;
    private final IdentityTokenMapper mapper;

    public UserIdentityLookup(JdbcTemplate jdbc, IdentityTokenMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** The Echno user this account is, if there is one. */
    public Optional<Long> userId(String issuer, String subject) {
        List<Long> linked = jdbc.queryForList(
                "SELECT user_id FROM user_identity WHERE issuer = ? AND subject = ?", Long.class, issuer, subject);
        return linked.stream().findFirst();
    }

    /** The Echno user behind a subject of the running provider. */
    public Optional<Long> userId(String subject) {
        return userId(mapper.issuer(), subject);
    }

    /** The account at the running provider of the user behind an employee, if they have one. */
    public Optional<ExternalUserId> accountOfEmployee(Long employeeId) {
        List<String> linked = jdbc.queryForList("""
                SELECT i.subject FROM employee e JOIN user_identity i ON i.user_id = e.user_id
                WHERE e.id = ? AND i.issuer = ?
                """, String.class, employeeId, mapper.issuer());
        return linked.stream().findFirst().map(ExternalUserId::new);
    }

    /** The user's account at the running provider, if they have one. */
    public Optional<ExternalUserId> accountOf(User user) {
        List<String> linked = jdbc.queryForList(
                "SELECT subject FROM user_identity WHERE user_id = ? AND issuer = ?",
                String.class, user.getId(), mapper.issuer());
        return linked.stream().findFirst().map(ExternalUserId::new);
    }
}
