package org.tornotron.echno_backend.wbs;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.wbs.WbsWorkbookReader.Result;
import org.tornotron.echno_backend.wbs.WbsWorkbookReader.SheetRow;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.tornotron.echno_backend.wbs.WbsSheets.HEADER;
import static org.tornotron.echno_backend.wbs.WbsSheets.xlsx;

/** Reading the layout of the WBS sheet Anand shared on ClickUp 14zdkkvwtnk. */
class WbsWorkbookReaderTest {

    private static Result read(byte[] bytes) {
        return WbsWorkbookReader.read(new ByteArrayInputStream(bytes));
    }

    @Test
    void readsTheSharedLayoutBelowATitleBlock() {
        Result result = read(xlsx(
                new Object[]{"House at Kakkanad: WBS"},
                new Object[]{},
                HEADER,
                new Object[]{1, 1, "PRE-CONSTRUCTION AND PROJECT MANAGEMENT", "OC", null, null, 147960},
                new Object[]{"1.1", 2, "Appointments", "OC"},
                new Object[]{},
                new Object[]{"1.1.1", 3, "Appoint building designer and structural engineer", null, "Owner", "A010", "1,20,000"}));

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.sheetName()).isEqualTo("WBS");
        assertThat(result.rows()).extracting(SheetRow::wbsCode).containsExactly("1", "1.1", "1.1.1");
        SheetRow top = result.rows().get(0);
        assertThat(top.rowNumber()).isEqualTo(4);
        assertThat(top.level()).isEqualTo(1);
        assertThat(top.workPackage()).isEqualTo("OC");
        assertThat(top.budget()).isEqualByComparingTo("147960");
        SheetRow leaf = result.rows().get(2);
        assertThat(leaf.rowNumber()).isEqualTo(7);
        assertThat(leaf.doneBy()).isEqualTo("Owner");
        assertThat(leaf.scheduleId()).isEqualTo("A010");
        assertThat(leaf.budget()).isEqualByComparingTo(new BigDecimal("120000"));
        assertThat(result.rows()).allSatisfy(row -> assertThat(row.errors()).isEmpty());
    }

    @Test
    void columnsMayComeInAnyOrderAndOnlyCodeAndElementAreRequired() {
        Result result = read(xlsx(
                new Object[]{"Title", "WBS No"},
                new Object[]{"Site works", "2"}));

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.rows()).singleElement().satisfies(row -> {
            assertThat(row.wbsCode()).isEqualTo("2");
            assertThat(row.title()).isEqualTo("Site works");
            assertThat(row.errors()).isEmpty();
        });
    }

    @Test
    void aLevelThatDisagreesWithTheCodeIsAnError() {
        Result result = read(xlsx(HEADER, new Object[]{"1.2", 3, "Survey"}));

        assertThat(result.rows().get(0).errors()).singleElement().asString().contains("does not match");
    }

    @Test
    void emptyRequiredCellsAndBadNumbersAreErrors() {
        Result result = read(xlsx(HEADER,
                new Object[]{null, 1, "No code"},
                new Object[]{"3", 1, null},
                new Object[]{"4", "one", "Bad level", null, null, null, "lots"},
                new Object[]{"5", 1, "Negative", null, null, null, -5}));

        assertThat(result.rows()).hasSize(4);
        assertThat(result.rows().get(0).errors()).anyMatch(e -> e.contains("WBS code is empty"));
        assertThat(result.rows().get(1).errors()).anyMatch(e -> e.contains("Element"));
        assertThat(result.rows().get(2).errors()).anyMatch(e -> e.contains("whole number"))
                .anyMatch(e -> e.contains("not a number"));
        assertThat(result.rows().get(3).errors()).anyMatch(e -> e.contains("negative"));
    }

    @Test
    void aNumericCodeWithADotCarriesAWarning() {
        Result result = read(xlsx(HEADER, new Object[]{1.2, 2, "Survey"}));

        assertThat(result.rows().get(0).wbsCode()).isEqualTo("1.2");
        assertThat(result.rows().get(0).warnings()).singleElement().asString().contains("trailing zeros");
    }

    @Test
    void aSheetWithoutTheHeaderIsAFileError() {
        Result result = read(xlsx(new Object[]{"Item", "Qty"}, new Object[]{"Cement", 10}));

        assertThat(result.rows()).isEmpty();
        assertThat(result.fileErrors()).singleElement().asString().contains("WBS code");
    }

    @Test
    void somethingThatIsNotAWorkbookIsAFileError() {
        Result result = read("wbs code,element\n1,Site".getBytes(StandardCharsets.UTF_8));

        assertThat(result.fileErrors()).singleElement().asString().contains(".xlsx");
    }
}
