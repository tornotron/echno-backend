package org.tornotron.echno_backend.billing.gateway;

/**
 * A provider call or a provider payload could not be completed or understood.
 *
 * <p>The message is for the log: it names the endpoint and quotes the provider's response.
 * When the provider answered and turned the request down for a reason it explained (a 4xx
 * with its own description), {@link #providerStatus()} and {@link #providerReason()} carry
 * that answer, and {@link #isProviderRefusal()} tells the error handler it may show the
 * reason to the caller.
 */
public class BillingGatewayException extends RuntimeException {

    private final Integer providerStatus;
    private final String providerReason;

    public BillingGatewayException(String message) {
        this(message, null, null, null);
    }

    public BillingGatewayException(String message, Throwable cause) {
        this(message, null, null, cause);
    }

    /**
     * @param providerStatus The HTTP status the provider answered with, or null when it never answered.
     * @param providerReason The provider's own human-readable explanation, or null when it gave none.
     */
    public BillingGatewayException(String message, Integer providerStatus, String providerReason, Throwable cause) {
        super(message, cause);
        this.providerStatus = providerStatus;
        this.providerReason = providerReason;
    }

    public Integer providerStatus() {
        return providerStatus;
    }

    public String providerReason() {
        return providerReason;
    }

    /**
     * Whether the provider answered and refused the request for a reason it gave, which is
     * the caller's to read (409). A timeout, a 5xx or a credentials failure is the provider
     * being unavailable to us (502) and carries nothing the caller can act on.
     */
    public boolean isProviderRefusal() {
        return providerStatus != null
                && (providerStatus == 400 || providerStatus == 409 || providerStatus == 422)
                && providerReason != null && !providerReason.isBlank();
    }
}
