package org.tornotron.echno_backend.common.identity.task;

import java.util.UUID;

/**
 * The provider call for one approved email change, made by {@link IdentityTaskWorker} after the
 * approval commits. Implemented beside the email change requests, which is where the addresses are
 * known. Each call reads the request as it is when the call runs and is safe to repeat.
 */
public interface EmailChangeDelivery {

    /**
     * Changes the address at the provider, then Echno's record of it. Does nothing once the request is
     * no longer approved and waiting. A refusal that trying again cannot cure is recorded on the
     * request; any other failure is thrown, so the worker tries again.
     */
    void apply(UUID request);

    /** The worker stopped trying: records the last error on the request so the person can be told. */
    void giveUp(UUID request, String error);
}
