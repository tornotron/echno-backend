package org.tornotron.echno_backend.user.emailchange;

/** Where a sign-in email change request stands. */
public enum EmailChangeStatus {
    /** Waiting for a System Admin. */
    PENDING,
    /** Approved; the identity provider is being changed, and Echno's record follows. */
    APPROVED,
    /** The new address is what the person signs in with, at the provider and in Echno. */
    APPLIED,
    /** A System Admin refused it. */
    REJECTED,
    /** The person withdrew it before a decision. */
    CANCELLED,
    /** Approved, but the identity provider refused the address or could not be reached for a day. */
    FAILED
}
