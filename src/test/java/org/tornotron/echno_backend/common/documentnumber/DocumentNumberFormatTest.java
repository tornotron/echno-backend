package org.tornotron.echno_backend.common.documentnumber;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every shape a document number can take, pinned per type, with and without the month, and the
 * 16-character GST limit on invoice numbers.
 */
class DocumentNumberFormatTest {

    private static final LocalDate MARCH_2027 = LocalDate.of(2027, 3, 9);
    private static final NumberingScheme YEAR_ONLY = new NumberingScheme("SCH", false);
    private static final NumberingScheme WITH_MONTH = new NumberingScheme("SCH", true);

    static Stream<Arguments> everyType() {
        return Stream.of(
                Arguments.of(DocumentNumberType.SITE_TRANSFER, "SCH-TRF-0042/2027", "SCH-TRF-0042/03/2027"),
                Arguments.of(DocumentNumberType.PURCHASE_ORDER, "SCH-PO-0042/2027", "SCH-PO-0042/03/2027"),
                Arguments.of(DocumentNumberType.INDENT, "SCH-IND-0042/2027", "SCH-IND-0042/03/2027"),
                Arguments.of(DocumentNumberType.GOODS_RECEIVED_NOTE, "SCH-GRN-0042/2027", "SCH-GRN-0042/03/2027"),
                Arguments.of(DocumentNumberType.LEAVE_REQUEST, "SCH-LR-0042/2027", "SCH-LR-0042/03/2027"),
                Arguments.of(DocumentNumberType.INSPECTION, "SCH-INSP-0042/2027", "SCH-INSP-0042/03/2027"),
                Arguments.of(DocumentNumberType.NCR, "SCH-NCR-0042/2027", "SCH-NCR-0042/03/2027"),
                Arguments.of(DocumentNumberType.PAYMENT, "SCH-PAY-0042/2027", "SCH-PAY-0042/03/2027"),
                Arguments.of(DocumentNumberType.JOURNAL_ENTRY, "SCH-JE-0042/2027", "SCH-JE-0042/03/2027"),
                Arguments.of(DocumentNumberType.CONSTRUCTION_PAYMENT, "SCH-CPMT-0042/2027", "SCH-CPMT-0042/03/2027"),
                Arguments.of(DocumentNumberType.EXPENSE, "SCH-EXP-0042/2027", "SCH-EXP-0042/03/2027"),
                Arguments.of(DocumentNumberType.RECEIPT, "SCH-RCP-0042/2027", "SCH-RCP-0042/03/2027"),
                Arguments.of(DocumentNumberType.LINKED_RECEIVABLE, "SCH-AR-0042/2027", "SCH-AR-0042/03/2027"),
                // Bills we record from others: standard shape, not our GST series.
                Arguments.of(DocumentNumberType.CONSTRUCTION_PURCHASE_BILL, "SCH-PB-0042/2027", "SCH-PB-0042/03/2027"),
                Arguments.of(DocumentNumberType.CONSTRUCTION_EXPENSE_BILL, "SCH-EB-0042/2027", "SCH-EB-0042/03/2027"),
                // GST tax documents: compact, and never with the month.
                Arguments.of(DocumentNumberType.INVOICE, "SCH/0042/2027", "SCH/0042/2027"),
                Arguments.of(DocumentNumberType.CONSTRUCTION_INVOICE, "SCH/C0042/2027", "SCH/C0042/2027"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyType")
    void formatsEachType_withAndWithoutTheMonth(DocumentNumberType type, String yearOnly, String withMonth) {
        assertThat(DocumentNumberFormat.format(type, YEAR_ONLY, 42, MARCH_2027)).isEqualTo(yearOnly);
        assertThat(DocumentNumberFormat.format(type, WITH_MONTH, 42, MARCH_2027)).isEqualTo(withMonth);
    }

    @Test
    void theTableAboveCoversEveryType() {
        assertThat(everyType().map(arguments -> arguments.get()[0]).toList())
                .containsExactlyInAnyOrder((Object[]) DocumentNumberType.values());
    }

    @Test
    void theYearAndMonthAreTheDocumentDates() {
        assertThat(DocumentNumberFormat.format(DocumentNumberType.PURCHASE_ORDER, WITH_MONTH, 7,
                LocalDate.of(2026, 12, 31))).isEqualTo("SCH-PO-0007/12/2026");
        assertThat(DocumentNumberFormat.format(DocumentNumberType.PURCHASE_ORDER, WITH_MONTH, 8,
                LocalDate.of(2027, 1, 1))).isEqualTo("SCH-PO-0008/01/2027");
    }

    @Test
    void theSequenceIsPaddedToFourDigitsAndGrowsBeyondThem() {
        assertThat(DocumentNumberFormat.format(DocumentNumberType.INDENT, YEAR_ONLY, 1, MARCH_2027))
                .isEqualTo("SCH-IND-0001/2027");
        assertThat(DocumentNumberFormat.format(DocumentNumberType.INDENT, YEAR_ONLY, 1234567, MARCH_2027))
                .isEqualTo("SCH-IND-1234567/2027");
    }

    @Test
    void theOrganizationPrefixOpensTheNumber() {
        NumberingScheme other = new NumberingScheme("AB12C", false);
        assertThat(DocumentNumberFormat.format(DocumentNumberType.GOODS_RECEIVED_NOTE, other, 3, MARCH_2027))
                .isEqualTo("AB12C-GRN-0003/2027");
        assertThat(DocumentNumberFormat.format(DocumentNumberType.INVOICE, other, 3, MARCH_2027))
                .isEqualTo("AB12C/0003/2027");
    }

    @Test
    void aSequenceBelowOneIsRefused() {
        assertThatThrownBy(() -> DocumentNumberFormat.format(DocumentNumberType.PURCHASE_ORDER, YEAR_ONLY, 0, MARCH_2027))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * GST caps an invoice number at 16 characters of letters, digits, hyphen and slash. Every GST
     * type, under the longest prefix allowed, with the month on or off, up to the millionth
     * invoice, fits. Past ten thousand the five-character prefix shortens the year to two digits.
     */
    @Test
    void everyGstNumber_fitsInSixteenCharacters_upToTheMillionthInvoice() {
        List<DocumentNumberType> gstTypes = Arrays.stream(DocumentNumberType.values())
                .filter(DocumentNumberType::isGstTaxDocument)
                .toList();
        assertThat(gstTypes).contains(DocumentNumberType.INVOICE, DocumentNumberType.CONSTRUCTION_INVOICE);

        for (DocumentNumberType type : gstTypes) {
            for (String prefix : List.of("AB", "ABC", "ABCD", "ABCDE")) {
                for (boolean month : List.of(false, true)) {
                    NumberingScheme scheme = new NumberingScheme(prefix, month);
                    for (long sequence : List.of(1L, 9L, 10L, 999L, 1000L, 9999L, 10000L, 99999L, 100000L, 999999L)) {
                        String number = DocumentNumberFormat.format(type, scheme, sequence, LocalDate.of(2099, 12, 31));
                        assertThat(number)
                                .as("%s under %s, month %s, sequence %d", type, prefix, month, sequence)
                                .hasSizeLessThanOrEqualTo(DocumentNumberFormat.GST_MAX_LENGTH)
                                .matches("[A-Z0-9/-]+");
                    }
                }
            }
        }
    }

    @Test
    void aGstNumberKeepsTheFullYearWhileItFits() {
        NumberingScheme longest = new NumberingScheme("ABCDE", true);
        assertThat(DocumentNumberFormat.format(DocumentNumberType.CONSTRUCTION_INVOICE, longest, 9999, MARCH_2027))
                .isEqualTo("ABCDE/C9999/2027");
        assertThat(DocumentNumberFormat.format(DocumentNumberType.CONSTRUCTION_INVOICE, longest, 10000, MARCH_2027))
                .isEqualTo("ABCDE/C10000/27");
    }

    @Test
    void aGstNumberThatCannotFitIsRefusedRatherThanIssued() {
        NumberingScheme longest = new NumberingScheme("ABCDE", false);
        assertThatThrownBy(() -> DocumentNumberFormat.format(
                DocumentNumberType.CONSTRUCTION_INVOICE, longest, 1_000_000, MARCH_2027))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("16");
    }

    @Test
    void theTwoInvoiceSeriesNeverPrintTheSameNumber() {
        assertThat(DocumentNumberFormat.format(DocumentNumberType.INVOICE, YEAR_ONLY, 5, MARCH_2027))
                .isNotEqualTo(DocumentNumberFormat.format(DocumentNumberType.CONSTRUCTION_INVOICE, YEAR_ONLY, 5, MARCH_2027));
    }

    @Test
    void onlyOutwardInvoicesAreGstTaxDocuments() {
        assertThat(Arrays.stream(DocumentNumberType.values()).filter(DocumentNumberType::isGstTaxDocument))
                .containsExactlyInAnyOrder(DocumentNumberType.INVOICE, DocumentNumberType.CONSTRUCTION_INVOICE);
    }

    @Test
    void periodOf_readsTheYearAndTheMonthWhenPrinted() {
        assertThat(DocumentNumberFormat.periodOf("SCH-PO-0042/2027"))
                .contains(new DocumentNumberFormat.NumberPeriod("2027", null));
        assertThat(DocumentNumberFormat.periodOf("SCH-PO-0042/03/2027"))
                .contains(new DocumentNumberFormat.NumberPeriod("2027", 3));
        assertThat(DocumentNumberFormat.periodOf("SCH/C0123/2027"))
                .contains(new DocumentNumberFormat.NumberPeriod("2027", null));
        assertThat(DocumentNumberFormat.periodOf("ABCDE/C10000/27"))
                .contains(new DocumentNumberFormat.NumberPeriod("27", null));
        assertThat(DocumentNumberFormat.periodOf("PO-2026-000007")).isEmpty();
        assertThat(DocumentNumberFormat.periodOf(null)).isEmpty();
    }

    @Test
    void aDateEditMayNotLeaveTheYearTheNumberCarries() {
        assertThatThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod("SCH-EXP-0007/2027",
                LocalDate.of(2027, 1, 10), LocalDate.of(2026, 12, 31), "expense", "expense date"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("within 2027")
                .hasMessageContaining("SCH-EXP-0007/2027");
        assertThatNoException().isThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod(
                "SCH-EXP-0007/2027", LocalDate.of(2027, 1, 10), LocalDate.of(2027, 12, 31), "expense", "expense date"));
    }

    @Test
    void aDateEditMayNotLeaveTheMonthWhenTheNumberShowsIt() {
        assertThatThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod("SCH-RCP-0007/03/2027",
                LocalDate.of(2027, 3, 10), LocalDate.of(2027, 4, 1), "receipt", "receipt date"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("within March 2027");
        assertThatNoException().isThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod(
                "SCH-RCP-0007/03/2027", LocalDate.of(2027, 3, 10), LocalDate.of(2027, 3, 31), "receipt", "receipt date"));
    }

    @Test
    void aTwoDigitYearMatchesItsCentury() {
        assertThatNoException().isThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod(
                "ABCDE/C10000/27", LocalDate.of(2027, 3, 10), LocalDate.of(2027, 8, 1), "invoice", "issue date"));
        assertThatThrownBy(() -> DocumentNumberFormat.requireDateWithinNumberPeriod("ABCDE/C10000/27",
                LocalDate.of(2027, 3, 10), LocalDate.of(2028, 1, 1), "invoice", "issue date"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void anUnchangedOrClearedDateOrAnEarlierShapeIsNotChecked() {
        assertThatNoException().isThrownBy(() -> {
            DocumentNumberFormat.requireDateWithinNumberPeriod("SCH-EXP-0007/2027",
                    LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 1), "expense", "expense date");
            DocumentNumberFormat.requireDateWithinNumberPeriod("SCH-EXP-0007/2027",
                    LocalDate.of(2027, 1, 1), null, "expense", "expense date");
            DocumentNumberFormat.requireDateWithinNumberPeriod("EXP-2026-000007",
                    LocalDate.of(2026, 1, 1), LocalDate.of(2030, 1, 1), "expense", "expense date");
        });
    }
}
