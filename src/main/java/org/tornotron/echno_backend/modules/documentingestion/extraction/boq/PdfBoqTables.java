package org.tornotron.echno_backend.modules.documentingestion.extraction.boq;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import org.tornotron.echno_backend.modules.documentingestion.parsing.TableRow;
import org.tornotron.echno_backend.modules.documentingestion.parsing.TableRow.Cell;

/**
 * Turns the ruled tables the worker read from a text PDF into sheets a BOQ is read from. A printed
 * BOQ runs one table over many pages, often with its header repeated on each page, so consecutive
 * tables with the same number of columns are joined into one group and read as one sheet. A table
 * with a different number of columns starts a new group. Rows of a group are numbered 1, 2, 3 in
 * reading order, so the sheet reader and its header detection work on them unchanged; each row keeps
 * its page, and each cell its box on that page, so a value still points at the place it was printed.
 *
 * <p>Cell references are rewritten to be unique within the group ({@code P3T1:B5} for cell B5 of the
 * first table on page 3), and merged-cell origins with them, since two tables both have a cell B5.
 * The grouping depends only on {@code tables.jsonl}, so reading a group again finds the same rows.
 */
public final class PdfBoqTables {

    /** Groups a document may yield; more means the tables are not one BOQ and a person splits the file. */
    public static final int MAX_GROUPS = 200;

    private PdfBoqTables() {
    }

    /**
     * One group of tables read as a sheet. {@code index} is its 0-based position, which stands in for a
     * sheet index; {@code rows} are numbered from 1 and carry their page.
     */
    public record Group(int index, String name, int firstPage, int lastPage, int tables, List<TableRow> rows) {
    }

    /**
     * The groups of a PDF's table rows, in page order. Rows of sheets are ignored, and so are pages the
     * filter refuses, which is how a BOQ inside a larger PDF is read only from its own pages.
     */
    public static List<Group> groups(List<TableRow> rows, IntPredicate pageFilter) {
        Map<String, List<TableRow>> tables = new LinkedHashMap<>();
        for (TableRow row : rows) {
            if (row.page() == null || !pageFilter.test(row.page())) {
                continue;
            }
            int table = row.table() == null ? 1 : row.table();
            tables.computeIfAbsent(row.page() + ":" + table, k -> new ArrayList<>()).add(row);
        }
        List<List<TableRow>> ordered = new ArrayList<>(tables.values());
        ordered.sort((a, b) -> {
            int byPage = Integer.compare(a.get(0).page(), b.get(0).page());
            return byPage != 0 ? byPage : Integer.compare(tableOf(a.get(0)), tableOf(b.get(0)));
        });

        List<Group> groups = new ArrayList<>();
        List<List<TableRow>> current = new ArrayList<>();
        int currentColumns = -1;
        for (List<TableRow> table : ordered) {
            int columns = columns(table);
            if (!current.isEmpty() && columns != currentColumns) {
                groups.add(group(groups.size(), current));
                current = new ArrayList<>();
            }
            current.add(table);
            currentColumns = columns;
        }
        if (!current.isEmpty()) {
            groups.add(group(groups.size(), current));
        }
        return name(groups);
    }

    /** The group at this index, or null when the tables no longer give one. */
    public static Group group(List<TableRow> rows, IntPredicate pageFilter, int index) {
        List<Group> all = groups(rows, pageFilter);
        return index >= 0 && index < all.size() ? all.get(index) : null;
    }

    private static Group group(int index, List<List<TableRow>> tables) {
        List<TableRow> out = new ArrayList<>();
        int number = 0;
        for (List<TableRow> table : tables) {
            List<TableRow> sorted = new ArrayList<>(table);
            sorted.sort((a, b) -> Integer.compare(a.row(), b.row()));
            for (TableRow row : sorted) {
                number++;
                String prefix = "P" + row.page() + "T" + tableOf(row) + ":";
                List<Cell> cells = new ArrayList<>(row.cells().size());
                for (Cell c : row.cells()) {
                    cells.add(new Cell(c.ref() == null ? null : prefix + c.ref(), c.col(), c.value(), c.type(), c.text(),
                            c.formula(), c.noCachedValue(), c.mergeOrigin() == null ? null : prefix + c.mergeOrigin(),
                            c.box()));
                }
                out.add(new TableRow(null, null, row.page(), row.table(), number, row.hidden(), cells));
            }
        }
        int first = tables.get(0).get(0).page();
        int last = tables.get(tables.size() - 1).get(0).page();
        return new Group(index, null, first, last, tables.size(), out);
    }

    /** "Page 3" or "Pages 3-17", with "table 2" added where two groups would read the same. */
    private static List<Group> name(List<Group> groups) {
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (Group g : groups) {
            seen.merge(pages(g), 1, Integer::sum);
        }
        Map<String, Integer> counter = new LinkedHashMap<>();
        List<Group> named = new ArrayList<>(groups.size());
        for (Group g : groups) {
            String base = pages(g);
            String name = base;
            if (seen.get(base) > 1) {
                name = base + ", table group " + counter.merge(base, 1, Integer::sum);
            }
            named.add(new Group(g.index(), name, g.firstPage(), g.lastPage(), g.tables(), g.rows()));
        }
        return named;
    }

    private static String pages(Group g) {
        return g.firstPage() == g.lastPage() ? "Page " + g.firstPage() : "Pages " + g.firstPage() + "-" + g.lastPage();
    }

    private static int columns(List<TableRow> table) {
        int max = 0;
        for (TableRow row : table) {
            for (Cell c : row.cells()) {
                max = Math.max(max, c.col());
            }
        }
        return max;
    }

    private static int tableOf(TableRow row) {
        return row.table() == null ? 1 : row.table();
    }
}
