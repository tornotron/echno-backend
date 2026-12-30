package org.tornotron.echno_backend.clientremark;

/** Where a remark stands. */
public enum ClientRemarkStatus {
    /** Waiting for the responsible person; while open it holds the item, if the organization says so. */
    OPEN,
    /** Answered with a note; it no longer holds the item. */
    RESOLVED
}
