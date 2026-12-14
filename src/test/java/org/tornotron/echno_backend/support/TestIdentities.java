package org.tornotron.echno_backend.support;

import jakarta.persistence.EntityManager;
import org.tornotron.echno_backend.user.User;

/**
 * Records a test user's account the way the application does, in {@code user_identity}, so that
 * a session whose subject is that account resolves to the user. The tests run the Keycloak adapter,
 * whose issuer and provider are both {@code keycloak}.
 *
 * <p>Through the test's own {@link EntityManager}, so the row is in the same transaction as the
 * user it names and goes with it.
 */
public final class TestIdentities {

    private TestIdentities() {
    }

    /** Links an already persisted user to the account {@code subject}. */
    public static void link(EntityManager entityManager, User user, String subject) {
        entityManager.flush();
        entityManager.createNativeQuery("""
                        INSERT INTO user_identity (id, provider, issuer, subject, user_id)
                        VALUES (gen_random_uuid(), 'keycloak', 'keycloak', :subject, :user)
                        """)
                .setParameter("subject", subject)
                .setParameter("user", user.getId())
                .executeUpdate();
    }
}
