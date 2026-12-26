package org.tornotron.echno_backend.billing.gateway;

import org.tornotron.echno_backend.billing.Plan;
import org.tornotron.echno_backend.billing.enums.BillingPeriod;
import org.tornotron.echno_backend.billing.gateway.dto.ChangePlanCommand;
import org.tornotron.echno_backend.billing.gateway.dto.CheckoutSignature;
import org.tornotron.echno_backend.billing.gateway.dto.CreateSubscriptionCommand;
import org.tornotron.echno_backend.billing.gateway.dto.GatewayCustomer;
import org.tornotron.echno_backend.billing.gateway.dto.GatewayPlanRef;
import org.tornotron.echno_backend.billing.gateway.dto.GatewaySubscription;
import org.tornotron.echno_backend.billing.gateway.dto.InitiateMandateCommand;
import org.tornotron.echno_backend.billing.gateway.dto.MandateAuthorization;
import org.tornotron.echno_backend.billing.gateway.dto.NormalizedBillingEvent;
import org.tornotron.echno_backend.billing.gateway.dto.OrgBillingProfile;

import java.util.List;

/**
 * The provider-neutral port to a payment provider. Only internal DTOs cross it; no provider
 * type or vocabulary does. One adapter per provider implements it, and exactly one instance is
 * wired per environment by {@link BillingGatewayConfiguration}: the Razorpay adapter when
 * {@code echno.billing.provider=razorpay} and its keys are present, otherwise the no-op
 * gateway, under which the application runs on manually provisioned subscriptions as it did
 * before any gateway existed.
 *
 * <p>Nothing on the request path calls this port to decide entitlement. The paywall reads the
 * {@code Subscription} projection, and the projection is written from the events this port
 * parses out of webhooks. See section 5 of the payment integration design.
 */
public interface BillingGateway {

    ProviderId providerId();

    /** Whether a real provider is behind this gateway. False for the no-op gateway. */
    boolean isEnabled();

    /**
     * The public key id the provider's browser checkout widget is initialised with. Never the
     * secret. Null when no provider is configured.
     */
    default String publicKeyId() {
        return null;
    }

    /**
     * Whether the signature the browser widget returned authenticates the payment against the
     * subscription or order it claims to have paid. Signed with the API key secret, not the
     * webhook secret. False under the no-op gateway.
     */
    default boolean verifyCheckoutSignature(CheckoutSignature result) {
        return false;
    }

    /** Finds or creates the provider customer that stands for the organization. */
    GatewayCustomer ensureCustomer(OrgBillingProfile org);

    /** Finds or creates the provider plan bound to an internal plan and interval. */
    GatewayPlanRef ensurePlan(Plan plan, BillingPeriod interval);

    /** Creates a provider subscription; the result carries the hosted authorization URL. */
    GatewaySubscription createSubscription(CreateSubscriptionCommand cmd);

    GatewaySubscription fetchSubscription(String providerSubscriptionId);

    void pauseSubscription(String providerSubscriptionId);

    void resumeSubscription(String providerSubscriptionId);

    /**
     * Cancels a provider subscription, at once or at the end of the current cycle, and returns
     * the provider's answer: the projection follows that, never the request. A cycle-end cancel
     * of a subscription with no cycle running yet (authorized, nothing charged) ends it at once,
     * since there is no paid period to run out; the answer then reports it cancelled.
     */
    GatewaySubscription cancelSubscription(String providerSubscriptionId, boolean atCycleEnd);

    GatewaySubscription changePlan(ChangePlanCommand cmd);

    /** Starts a hosted mandate registration; returns where to send the payer. */
    MandateAuthorization initiateMandate(InitiateMandateCommand cmd);

    /** Whether the signature header authenticates the raw body. The only gate on the webhook path. */
    boolean verifySignature(byte[] rawBody, String signatureHeader);

    /** The normalized events in a verified webhook body: zero or more. */
    List<NormalizedBillingEvent> parseEvents(byte[] rawBody);
}
