package org.tornotron.echno_backend.modules.assistant.llm;

/**
 * The model could not be reached, was not configured, or answered with an error. The message is
 * written for the person asking: it names no endpoint and carries nothing from the upstream
 * response, which belongs in the log.
 */
public class LlmUnavailableException extends RuntimeException {

    private final int reportedTokens;

    public LlmUnavailableException(String message) {
        this(message, 0);
    }

    public LlmUnavailableException(String message, int reportedTokens) {
        super(message);
        this.reportedTokens = Math.max(0, reportedTokens);
    }

    public LlmUnavailableException(String message, Throwable cause) {
        super(message, cause);
        this.reportedTokens = 0;
    }

    /** Tokens reported by the upstream response before validation failed, or 0 if unavailable. */
    public int getReportedTokens() {
        return reportedTokens;
    }
}
