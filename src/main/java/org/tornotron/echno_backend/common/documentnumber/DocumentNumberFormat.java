package org.tornotron.echno_backend.common.documentnumber;

import org.tornotron.echno_backend.common.exception.InvalidRequestException;

import java.time.LocalDate;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes a document number from its parts. Pure, so every shape can be pinned by a unit test.
 *
 * <p>Two shapes:
 * <ul>
 *   <li>The standard one, {@code <prefix>-<code>-<sequence>/<year>}, or with the month
 *       {@code <prefix>-<code>-<sequence>/<MM>/<year>}: {@code SCH-PO-0042/2027},
 *       {@code SCH-PO-0042/03/2027}. Not length-capped.</li>
 *   <li>The compact one for GST tax documents, {@code <prefix>/<series><sequence>/<year>}:
 *       {@code SCH/0123/2027}, {@code SCH/C0123/2027}. GST (CGST Rules, rule 46(b)) caps an invoice
 *       number at 16 characters of letters, digits, hyphen and slash. The month is never included,
 *       since with a five-character prefix there is no room for it. If a long sequence would push
 *       the number past 16 characters, the year is written with two digits instead of four; only
 *       a number that still does not fit is refused, which with the 2 to 5 character prefix takes
 *       a sequence of at least a million.</li>
 * </ul>
 *
 * <p>The sequence is zero-padded to four digits and grows beyond them without truncation. The year
 * and month are those of the document date. The counter behind the sequence never restarts, so the
 * year is a label and plays no part in keeping numbers unique.
 */
public final class DocumentNumberFormat {

    /** The longest invoice number GST accepts. */
    public static final int GST_MAX_LENGTH = 16;

    /** Width the sequence is zero-padded to. */
    static final int SEQUENCE_WIDTH = 4;

    /** A number in the standard shape: prefix, code, sequence, optional month, four-digit year. */
    private static final Pattern STANDARD = Pattern.compile(
            "^[A-Z0-9]{2,5}-[A-Z]+-[0-9]+(?:/([0-9]{2}))?/([0-9]{4})$");

    /** A number in the compact GST shape: prefix, optional series letter, sequence, year. */
    private static final Pattern GST = Pattern.compile("^[A-Z0-9]{2,5}/[A-Z]?[0-9]+/([0-9]{2}|[0-9]{4})$");

    private DocumentNumberFormat() {
    }

    /**
     * The period a number in either current shape is labelled with: its year, and its month when it
     * prints one. Empty for a number in any other shape, such as the earlier {@code PO-2026-000007}.
     */
    public static Optional<NumberPeriod> periodOf(String number) {
        if (number == null) {
            return Optional.empty();
        }
        Matcher standard = STANDARD.matcher(number);
        if (standard.matches()) {
            Integer month = standard.group(1) == null ? null : Integer.parseInt(standard.group(1));
            return Optional.of(new NumberPeriod(standard.group(2), month));
        }
        Matcher gst = GST.matcher(number);
        if (gst.matches()) {
            return Optional.of(new NumberPeriod(gst.group(1), null));
        }
        return Optional.empty();
    }

    /**
     * Refuses an edit that moves a numbered document's date out of the period its number carries.
     * The number cannot follow the date, since a number is never reissued, so a document whose
     * number reads {@code /2026} keeps a 2026 date (and, when the number prints the month, a date in
     * that month). Nothing is checked when the date is unchanged or cleared, or when the number is in
     * an earlier shape.
     *
     * @param what         what the document is called in the message, for example "expense"
     * @param dateName     what its date is called, for example "expense date"
     * @throws InvalidRequestException if the new date falls outside the number's period
     */
    public static void requireDateWithinNumberPeriod(String number, LocalDate currentDate, LocalDate newDate,
                                                     String what, String dateName) {
        if (newDate == null || Objects.equals(currentDate, newDate)) {
            return;
        }
        periodOf(number).filter(period -> !period.contains(newDate)).ifPresent(period -> {
            throw new InvalidRequestException("The " + dateName + " can only change within " + period.describe()
                    + ", the period in " + what + " number " + number + ". The number stays as it is; to date the "
                    + what + " in another period, cancel it and record a new one.");
        });
    }

    /** The year (and month, when the number prints one) a number is labelled with. */
    public record NumberPeriod(String year, Integer month) {

        /** Whether {@code date} falls in this period. A two-digit year matches its last two digits. */
        public boolean contains(LocalDate date) {
            String dateYear = String.valueOf(date.getYear());
            boolean yearMatches = year.length() == 4
                    ? dateYear.equals(year)
                    : dateYear.endsWith(year);
            return yearMatches && (month == null || date.getMonthValue() == month);
        }

        String describe() {
            String fullYear = year.length() == 4 ? year : "20" + year;
            return month == null
                    ? fullYear
                    : Month.of(month).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + fullYear;
        }
    }

    /**
     * The number a document of {@code type} gets as the {@code sequence}-th of its family in an
     * organization numbering as {@code scheme}, dated {@code documentDate}.
     *
     * @throws IllegalStateException if a GST tax document's number cannot be made to fit in
     *                               {@value #GST_MAX_LENGTH} characters
     */
    public static String format(DocumentNumberType type, NumberingScheme scheme, long sequence,
                                LocalDate documentDate) {
        if (sequence < 1) {
            throw new IllegalArgumentException("A document sequence starts at 1, got " + sequence);
        }
        String padded = pad(sequence);
        if (type.isGstTaxDocument()) {
            return gst(type, scheme, padded, documentDate);
        }
        StringBuilder number = new StringBuilder()
                .append(scheme.prefix()).append('-')
                .append(type.getCode()).append('-')
                .append(padded).append('/');
        if (scheme.includeMonth()) {
            number.append(String.format("%02d", documentDate.getMonthValue())).append('/');
        }
        return number.append(documentDate.getYear()).toString();
    }

    private static String gst(DocumentNumberType type, NumberingScheme scheme, String padded,
                              LocalDate documentDate) {
        String head = scheme.prefix() + "/" + type.getGstSeries() + padded + "/";
        String fullYear = head + documentDate.getYear();
        if (fullYear.length() <= GST_MAX_LENGTH) {
            return fullYear;
        }
        String shortYear = head + String.format("%02d", documentDate.getYear() % 100);
        if (shortYear.length() <= GST_MAX_LENGTH) {
            return shortYear;
        }
        throw new IllegalStateException("A " + type + " number for sequence " + padded + " under prefix "
                + scheme.prefix() + " cannot fit in the " + GST_MAX_LENGTH + " characters GST allows");
    }

    private static String pad(long sequence) {
        return String.format("%0" + SEQUENCE_WIDTH + "d", sequence);
    }
}
