package org.tornotron.echno_backend.common.identity;

/**
 * The provider refused an address because another of its accounts already has it. Trying again does
 * not help, so the caller records the refusal instead of retrying.
 */
public class EmailUnavailableException extends RuntimeException {

    public EmailUnavailableException(String message) {
        super(message);
    }
}
