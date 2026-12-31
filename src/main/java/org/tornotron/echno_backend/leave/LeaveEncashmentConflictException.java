package org.tornotron.echno_backend.leave;

/**
 * An encashment request that clashes with the state it would change: another request of the same
 * employee is already pending, or the balance fell below the threshold before approval. Maps to 409.
 */
public class LeaveEncashmentConflictException extends RuntimeException {
    public LeaveEncashmentConflictException(String message) {
        super(message);
    }
}
