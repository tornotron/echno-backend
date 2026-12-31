package org.tornotron.echno_backend.leave.enums;

public enum TransactionType {
    OPENING_BALANCE,
    ACCRUAL,
    CARRY_FORWARD,
    DEDUCTION,
    REVERSAL,
    ADJUSTMENT,
    EXPIRY,
    /** Days paid out on an approved Earned Leave encashment, as a negative figure. */
    ENCASHMENT
}
