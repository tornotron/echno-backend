package org.tornotron.echno_backend.common.documentnumber;

import java.time.LocalDate;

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

    private DocumentNumberFormat() {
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
