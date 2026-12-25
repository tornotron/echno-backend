package org.tornotron.echno_backend.leave;

import org.tornotron.echno_backend.common.exception.InvalidRequestException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Rounding for leave-day figures.
 *
 * <p>Day counts are held as {@code double}, and a monthly accrual of
 * {@code annualQuota / 12} rarely divides evenly: a 91-day quota accrued for eight
 * months produces {@code 60.666666666666664}, which is a binary-floating-point
 * artefact of a value that is itself recurring. Every figure the balance reports is
 * therefore rounded to {@link #SCALE} decimal places before it is stored or
 * returned, so no such artefact reaches the API or the screen.
 *
 * <p>Rounding is HALF_UP on the reported figure only. The accrual ledger keeps the
 * exact monthly amounts, so a year's twelve monthly accruals still add up to the
 * annual quota.
 */
public final class LeaveDays {

    /** Decimal places a reported day figure carries. */
    public static final int SCALE = 2;

    private LeaveDays() {
    }

    /**
     * Refuses a day count typed by a person that is not a whole or half number of days. Leave is
     * booked in half days, so grants, limits and corrections are entered in the same step. An
     * accrual rate is not a day count of this kind and is not checked.
     *
     * @param days  The entered count; null is accepted and means the field was not given.
     * @param field The request field, named in the refusal.
     * @throws InvalidRequestException if the count is not a multiple of 0.5.
     */
    public static void requireHalfDayStep(Double days, String field) {
        if (days != null && days * 2 != Math.rint(days * 2)) {
            throw new InvalidRequestException(field + " must be in steps of half a day, but was " + days);
        }
    }

    /**
     * The count rounded down to a half day, for telling a person what they can book. A request is
     * always a multiple of half a day, so this refuses nothing that the exact figure would allow.
     *
     * @param days The raw day count.
     * @return The largest multiple of 0.5 that does not exceed the reported figure.
     */
    public static double floorToHalf(double days) {
        return Math.floor(round(days) * 2) / 2;
    }

    /**
     * Rounds a day count to the reported precision.
     *
     * @param days The raw day count.
     * @return The count rounded to {@link #SCALE} decimal places.
     */
    public static double round(double days) {
        return BigDecimal.valueOf(days).setScale(SCALE, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * Rounds a day count that may be absent, treating absence as zero.
     *
     * @param days The raw day count, possibly null.
     * @return The rounded count, or {@code 0.0} when the count is null.
     */
    public static double round(Double days) {
        return days == null ? 0.0 : round(days.doubleValue());
    }
}
