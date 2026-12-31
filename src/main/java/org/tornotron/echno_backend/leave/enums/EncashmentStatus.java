package org.tornotron.echno_backend.leave.enums;

/** Where an Earned Leave encashment request stands. Only a PENDING request can be decided or cancelled. */
public enum EncashmentStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED
}
