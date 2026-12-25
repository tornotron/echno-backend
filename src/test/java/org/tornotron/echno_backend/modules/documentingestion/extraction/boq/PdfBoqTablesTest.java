package org.tornotron.echno_backend.modules.documentingestion.extraction.boq;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.modules.documentingestion.extraction.boq.BoqSheetExtractor.Line;
import org.tornotron.echno_backend.modules.documentingestion.extraction.boq.BoqSheetExtractor.Mapping;
import org.tornotron.echno_backend.modules.documentingestion.extraction.boq.BoqSheetExtractor.Result;
import org.tornotron.echno_backend.modules.documentingestion.parsing.TableRow;
import org.tornotron.echno_backend.modules.documentingestion.parsing.TableRow.Cell;

/**
 * A BOQ read from the ruled tables of a text PDF: tables joined across pages, numbers printed as text
 * read with no "held as text" flag, and every value pointing at its page and box.
 */
class PdfBoqTablesTest {

    @Test
    void theWorkersGoldenPdfJoinsBothPagesIntoOneSheetWithItsHeaderFound() {
        List<TableRow> rows = BoqRows.golden("golden-pdf.tables.jsonl");

        List<PdfBoqTables.Group> groups = PdfBoqTables.groups(rows, page -> true);

        assertThat(groups).singleElement().satisfies(g -> {
            assertThat(g.name()).isEqualTo("Pages 1-2");
            assertThat(g.tables()).isEqualTo(2);
            assertThat(g.rows()).extracting(TableRow::row).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9);
            assertThat(g.rows()).extracting(TableRow::page).containsExactly(1, 1, 1, 1, 2, 2, 2, 2, 2);
        });
        BoqHeaderDetector.Detection header = BoqHeaderDetector.detect(groups.get(0).rows()).orElseThrow();
        assertThat(header.headerRow()).isEqualTo(1);
        assertThat(header.complete()).isTrue();
    }

    @Test
    void rowsFromAPdfCarryPageAndBoxAndNoNumberAsTextFlag() {
        PdfBoqTables.Group group = PdfBoqTables.groups(BoqRows.golden("golden-pdf.tables.jsonl"), page -> true).get(0);
        Mapping mapping = BoqHeaderDetector.detect(group.rows())
                .map(d -> new Mapping(d.headerRow(), d.columns(), null, true)).orElseThrow();

        Result result = BoqSheetExtractor.extract(group.rows(), false, mapping);

        Line masonry = result.lines().stream().filter(l -> l.page() == 1 && l.itemCode().equals("3")).findFirst()
                .orElseThrow();
        assertThat(masonry.description()).isEqualTo("Brick masonry in cement mortar");
        assertThat(masonry.quantity()).isEqualByComparingTo("42.75");
        assertThat(masonry.rate()).isEqualByComparingTo("6150");
        assertThat(masonry.amount()).isEqualByComparingTo("262912.50");
        assertThat(masonry.flags()).isEmpty();
        assertThat(masonry.sources().get(BoqField.AMOUNT).page()).isEqualTo(1);
        assertThat(masonry.sources().get(BoqField.AMOUNT).box()).containsExactly(0.7896, 0.316, 0.9071, 0.3421);
        assertThat(masonry.sources().get(BoqField.AMOUNT).text()).isEqualTo("2,62,912.50");
        assertThat(result.lines()).noneSatisfy(l -> assertThat(l.flags()).extracting(f -> f.code())
                .contains("NUMBER_AS_TEXT"));
        assertThat(result.lines()).filteredOn(l -> l.page() == 2).extracting(Line::section)
                .containsOnly("Part A: civil works");
        assertThat(result.summary().items()).as("the header repeated on page 2 is not an item").isEqualTo(6);
    }

    @Test
    void aSheetReadTheSameWayStillFlagsANumberHeldAsText() {
        List<TableRow> rows = new BoqRows("BOQ", 0).row(1, BoqSheetExtractorTest.HEADER)
                .row(2, "1", "Earthwork", "cum", "1,200", "250", "3,00,000").rows();

        Result result = BoqSheetExtractor.extract(rows, false, BoqSheetExtractorTest.standard(1));

        assertThat(result.lines().get(0).flags()).extracting(f -> f.code()).contains("NUMBER_AS_TEXT");
        assertThat(result.lines().get(0).page()).isNull();
        assertThat(result.lines().get(0).sources().get(BoqField.QUANTITY).page()).isNull();
    }

    @Test
    void aTableWithOtherColumnsStartsANewGroupAndPagesOutsideTheFilterAreLeftOut() {
        List<TableRow> rows = new ArrayList<>();
        rows.addAll(table(3, 1, 6, "Item", "Description", "Unit", "Qty", "Rate", "Amount"));
        rows.addAll(table(4, 1, 6, "1", "Earthwork", "cum", "10", "200", "2,000"));
        rows.addAll(table(4, 2, 3, "Name", "Address", "Phone"));
        rows.addAll(table(5, 1, 3, "Firm", "Chennai", "000"));
        rows.addAll(table(9, 1, 6, "2", "PCC", "cum", "5", "5,000", "25,000"));

        List<PdfBoqTables.Group> all = PdfBoqTables.groups(rows, page -> true);
        List<PdfBoqTables.Group> boqPages = PdfBoqTables.groups(rows, page -> page <= 4);

        assertThat(all).extracting(PdfBoqTables.Group::name).containsExactly("Pages 3-4", "Pages 4-5", "Page 9");
        assertThat(all).extracting(PdfBoqTables.Group::index).containsExactly(0, 1, 2);
        assertThat(all.get(0).rows()).extracting(TableRow::row).containsExactly(1, 2);
        assertThat(boqPages).extracting(PdfBoqTables.Group::name).containsExactly("Pages 3-4", "Page 4");
        assertThat(PdfBoqTables.group(rows, page -> true, 3)).isNull();
    }

    @Test
    void cellReferencesAndMergeOriginsAreMadeUniqueAcrossTables() {
        List<TableRow> rows = new ArrayList<>();
        rows.addAll(table(1, 1, 2, "Item", "Description"));
        rows.addAll(table(2, 1, 2, "Item", "Description"));

        PdfBoqTables.Group group = PdfBoqTables.groups(rows, page -> true).get(0);

        assertThat(group.rows()).flatExtracting(TableRow::cells).extracting(Cell::ref)
                .containsExactly("P1T1:A1", "P1T1:B1", "P2T1:A1", "P2T1:B1");
    }

    @Test
    void twoGroupsOnTheSamePagesAreToldApart() {
        List<TableRow> rows = new ArrayList<>();
        rows.addAll(table(2, 1, 6, "Item", "Description", "Unit", "Qty", "Rate", "Amount"));
        rows.addAll(table(2, 2, 3, "Name", "Address", "Phone"));

        assertThat(PdfBoqTables.groups(rows, page -> true)).extracting(PdfBoqTables.Group::name)
                .containsExactly("Page 2, table group 1", "Page 2, table group 2");
    }

    /** One one-row table on a page, in the worker's PDF shape: text cells with boxes. */
    private static List<TableRow> table(int page, int table, int columns, String... texts) {
        List<Cell> cells = new ArrayList<>();
        for (int col = 1; col <= columns; col++) {
            String text = texts[col - 1];
            cells.add(new Cell(BoqRows.column(col) + "1", col, JsonNodeFactory.instance.textNode(text), "TEXT", text,
                    false, false, null, List.of(0.1 * col, 0.2, 0.1 * col + 0.1, 0.25)));
        }
        return List.of(new TableRow(null, null, page, table, 1, false, cells));
    }
}
