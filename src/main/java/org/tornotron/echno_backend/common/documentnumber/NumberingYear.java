package org.tornotron.echno_backend.common.documentnumber;

import java.time.LocalDate;
import java.time.Month;

/**
 * The year a document counter runs over, and so the year printed in the number and the point
 * at which the counter starts again from one.
 */
public enum NumberingYear {

    /** 1 January to 31 December, labelled with that year. */
    CALENDAR {
        @Override
        public int labelFor(LocalDate siteDate) {
            return siteDate.getYear();
        }
    },

    /**
     * The Indian fiscal year, 1 April to 31 March, labelled with the year it ends in: a document
     * raised on 26 December 2026 belongs to FY 2026-27 and carries 2027. That is the label the
     * old {@code document_sequence} counter printed, kept so existing and new numbers agree.
     */
    FISCAL {
        @Override
        public int labelFor(LocalDate siteDate) {
            return siteDate.getMonthValue() >= Month.APRIL.getValue()
                    ? siteDate.getYear() + 1
                    : siteDate.getYear();
        }
    };

    /**
     * The year label a document raised on {@code siteDate} carries. The date must already be the
     * site date, read through the {@code @SiteClock} clock, so the year turns over at midnight at
     * the sites rather than at midnight UTC.
     */
    public abstract int labelFor(LocalDate siteDate);
}
