package org.tornotron.echno_backend.common.documentnumber;

/**
 * How one organization's document numbers are written: the prefix that opens every number, and
 * whether the month of the document date goes between the sequence and the year.
 *
 * @param prefix       2 to 5 uppercase letters or digits, for example {@code SCH}
 * @param includeMonth true for {@code SCH-PO-0042/03/2027}, false for {@code SCH-PO-0042/2027}
 */
public record NumberingScheme(String prefix, boolean includeMonth) {

    public NumberingScheme {
        if (!DocumentNumberPrefix.isValid(prefix)) {
            throw new IllegalArgumentException("Not a valid document number prefix: " + prefix);
        }
    }
}
