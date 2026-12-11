package org.tornotron.echno_backend.common.identity.workos;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * The WorkOS environment this stack signs in with.
 *
 * @param apiKey                         the environment's secret API key. Never logged.
 * @param clientId                       the Application's client id. Signing keys and the default issuer are
 *                                       derived from it.
 * @param apiUrl                         the API's address, {@code https://api.workos.com} unless a test points
 *                                       it elsewhere.
 * @param organizationExternalIdPrefix   put in front of the Echno organization id to make a WorkOS
 *                                       organization's {@code external_id}. Empty by default, so the
 *                                       {@code external_id} is the bare Echno id. Two stacks that share one
 *                                       WorkOS environment each need their own prefix: their databases both
 *                                       number organizations from 1, and without one the second stack would
 *                                       adopt the first stack's organization and its memberships.
 */
@ConfigurationProperties("echno.identity.workos")
public record WorkOsSettings(String apiKey, String clientId, URI apiUrl, String organizationExternalIdPrefix) {

    /**
     * Letters, digits and {@code . _ : -}, so the prefix is safe in the lookup path and in a log line, and
     * not ending in a digit. The Echno id is all digits, so a prefix that ends in one would blur the
     * boundary: {@code k8s1} with organization 2 and {@code k8s} with organization 12 would both be
     * {@code k8s12}. Ending in a non-digit keeps every prefix and id pair distinct, the empty prefix included.
     */
    private static final Pattern PREFIX = Pattern.compile("|[A-Za-z0-9._:-]{0,31}[A-Za-z._:-]");

    @ConstructorBinding
    public WorkOsSettings {
        organizationExternalIdPrefix = organizationExternalIdPrefix == null ? "" : organizationExternalIdPrefix.trim();
        if (!PREFIX.matcher(organizationExternalIdPrefix).matches()) {
            throw new IllegalArgumentException("echno.identity.workos.organization-external-id-prefix may hold up to"
                    + " 32 letters, digits, '.', '_', ':' or '-', not ending in a digit, not '" + organizationExternalIdPrefix + "'");
        }
    }

    /** No prefix: the {@code external_id} is the bare Echno organization id. */
    public WorkOsSettings(String apiKey, String clientId, URI apiUrl) {
        this(apiKey, clientId, apiUrl, "");
    }

    /** Where the Application's signing keys are published. It answers with no credentials. */
    public URI jwksUri() {
        return apiUrl.resolve("/sso/jwks/" + clientId);
    }

    /**
     * The issuer WorkOS writes into this Application's tokens on its own domain. A custom auth domain
     * changes what tokens carry, but not this value, which is why {@link WorkOsTokenMapper} stores it.
     */
    public String defaultIssuer() {
        return apiUrl.resolve("/user_management/" + clientId).toString();
    }

    @Override
    public String toString() {
        return "WorkOsSettings[clientId=" + clientId + ", apiUrl=" + apiUrl
                + ", organizationExternalIdPrefix=" + organizationExternalIdPrefix + "]";
    }
}
