package org.tornotron.echno_backend.modules.workprogress.billing.payment.authorizer;

/**
 * A signature began under one payment authorizer and the project named another, or none, before it
 * could be recorded (#1211). Nothing was written. Answered as 409 so the client reloads the payment,
 * which shows who holds the authority now, instead of retrying the same signature.
 */
public class PaymentAuthorizerChangedException extends RuntimeException {

    private final String currentAuthorizer;

    /**
     * @param currentAuthorizer the name of the active authorizer the project now names, or {@code null}
     *        when it names no one who can sign
     */
    public PaymentAuthorizerChangedException(String currentAuthorizer) {
        super("The project's payment authorizer was changed while this authorization was in progress, so it "
                + "was not recorded. " + (currentAuthorizer == null
                        ? "The project now has no active payment authorizer."
                        : "The authorizer is now " + currentAuthorizer + ".")
                + " Reload the payment; whoever holds the payment authority now can authorize it.");
        this.currentAuthorizer = currentAuthorizer;
    }

    /** The active authorizer the project names now, or {@code null}. */
    public String getCurrentAuthorizer() {
        return currentAuthorizer;
    }
}
