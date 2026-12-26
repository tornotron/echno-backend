package org.tornotron.echno_backend.finance.common.csv;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CsvUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = {"=SUM(A1)", "+91 99999 99999", "-2+3", "@cmd", "\t=1", "-", "'=1"})
    void aFormulaLikeFieldIsGuardedAndReadsBackUnchanged(String field) {
        String line = CsvUtils.toLine(List.of(field));

        assertThat(line).startsWith("'");
        assertThat(CsvUtils.parse(line)).containsExactly(List.of(field));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\r=1", "=1,2", "=HYPERLINK(\"x\")"})
    void aGuardedFieldThatNeedsQuotingIsGuardedInsideTheQuotes(String field) {
        String line = CsvUtils.toLine(List.of(field));

        assertThat(line).startsWith("\"'");
        assertThat(CsvUtils.parse(line)).containsExactly(List.of(field));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1500.00", "+12", "-.5", "-1E+3", "Cement", "a=b", "'quoted'"})
    void numbersAndOrdinaryTextAreWrittenAsTheyAre(String field) {
        assertThat(CsvUtils.toLine(List.of(field))).isEqualTo(field);
        assertThat(CsvUtils.parse(field)).containsExactly(List.of(field));
    }
}
