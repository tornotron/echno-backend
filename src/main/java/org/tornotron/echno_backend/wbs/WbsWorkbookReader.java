package org.tornotron.echno_backend.wbs;

import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads a client's WBS from the first sheet of an .xlsx workbook that carries a header row.
 *
 * <p>The layout is the one Anand shared on ClickUp 14zdkkvwtnk: columns {@code WBS code},
 * {@code Level}, {@code Element}, {@code Package}, {@code Done by}, {@code Schedule ID} and
 * {@code Budget (Rs)}. Only the WBS code and the element name are required; the columns may come
 * in any order, and the header may sit below a title block (the first 20 rows are searched). Header
 * names are matched without case, spaces or punctuation, and a few common synonyms are accepted
 * (Title or Activity for Element, Work package for Package, Activity ID for Schedule ID).
 *
 * <p>This class only reads and checks each row on its own. Whether a row creates or updates an
 * element, and whether its parent exists, is {@link WbsImportService}'s question.
 */
final class WbsWorkbookReader {

    static final int MAX_ROWS = 2000;
    private static final int HEADER_SEARCH_ROWS = 20;

    enum Column { CODE, LEVEL, TITLE, PACKAGE, DONE_BY, SCHEDULE_ID, BUDGET }

    /** One data row as read, with the problems found in it on its own. */
    record SheetRow(int rowNumber, String wbsCode, Integer level, String title, String workPackage,
                    String doneBy, String scheduleId, BigDecimal budget, List<String> errors,
                    List<String> warnings) {}

    /** The rows of the sheet, or the reason the file could not be read at all. */
    record Result(String sheetName, List<SheetRow> rows, List<String> fileErrors) {}

    private WbsWorkbookReader() {
    }

    static Result read(InputStream in) {
        try (ReadableWorkbook workbook = new ReadableWorkbook(in)) {
            List<Sheet> sheets = workbook.getSheets().toList();
            for (Sheet sheet : sheets) {
                Result result = readSheet(sheet);
                if (result != null) {
                    return result;
                }
            }
            return new Result(null, List.of(), List.of("No sheet has a header row with a \"WBS code\" "
                    + "and an \"Element\" column in its first " + HEADER_SEARCH_ROWS + " rows."));
        } catch (IOException | RuntimeException e) {
            return new Result(null, List.of(), List.of("The file could not be read as an Excel workbook (.xlsx). "
                    + "Save it from Excel as .xlsx and try again."));
        }
    }

    // Null when the sheet has no header row, so the next sheet is tried.
    private static Result readSheet(Sheet sheet) throws IOException {
        try (Stream<Row> stream = sheet.openStream()) {
            Iterator<Row> rows = stream.iterator();
            Map<Column, Integer> columns = null;
            int scanned = 0;
            while (columns == null && rows.hasNext() && scanned < HEADER_SEARCH_ROWS) {
                columns = header(rows.next());
                scanned++;
            }
            if (columns == null) {
                return null;
            }
            List<SheetRow> out = new ArrayList<>();
            List<String> fileErrors = new ArrayList<>();
            while (rows.hasNext()) {
                Row row = rows.next();
                SheetRow parsed = dataRow(row, columns);
                if (parsed == null) {
                    continue;
                }
                if (out.size() == MAX_ROWS) {
                    fileErrors.add("The sheet has more than " + MAX_ROWS + " rows. Split it into smaller files.");
                    break;
                }
                out.add(parsed);
            }
            if (out.isEmpty() && fileErrors.isEmpty()) {
                fileErrors.add("The sheet \"" + sheet.getName() + "\" has a header row but no WBS rows under it.");
            }
            return new Result(sheet.getName(), out, fileErrors);
        }
    }

    private static Map<Column, Integer> header(Row row) {
        Map<Column, Integer> found = new HashMap<>();
        for (int i = 0; i < row.getCellCount(); i++) {
            String name = normalise(text(row.getCell(i)));
            if (name == null) {
                continue;
            }
            Column column = columnFor(name);
            if (column != null) {
                found.putIfAbsent(column, i);
            }
        }
        return found.containsKey(Column.CODE) && found.containsKey(Column.TITLE) ? found : null;
    }

    private static Column columnFor(String name) {
        return switch (name) {
            case "wbscode", "wbs", "wbsno", "wbsnumber", "code" -> Column.CODE;
            case "level", "wbslevel" -> Column.LEVEL;
            case "element", "elementname", "title", "activity", "activityname", "name" -> Column.TITLE;
            case "package", "workpackage", "pkg" -> Column.PACKAGE;
            case "doneby", "responsible", "responsibleparty" -> Column.DONE_BY;
            case "scheduleid", "schid", "activityid" -> Column.SCHEDULE_ID;
            default -> name.startsWith("budget") ? Column.BUDGET : null;
        };
    }

    // Null for a row with nothing in any recognised column.
    private static SheetRow dataRow(Row row, Map<Column, Integer> columns) {
        Map<Column, Cell> cells = new HashMap<>();
        boolean any = false;
        for (Map.Entry<Column, Integer> e : columns.entrySet()) {
            Cell cell = e.getValue() < row.getCellCount() ? row.getCell(e.getValue()) : null;
            cells.put(e.getKey(), cell);
            any |= text(cell) != null;
        }
        if (!any) {
            return null;
        }
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        Cell codeCell = cells.get(Column.CODE);
        String code = text(codeCell);
        if (code == null) {
            errors.add("WBS code is empty.");
        } else if (code.length() > 50) {
            errors.add("WBS code is longer than 50 characters.");
        } else if (isNumber(codeCell) && code.contains(".")) {
            warnings.add("The WBS code cell is a number, so Excel drops trailing zeros (1.10 reads as 1.1). "
                    + "Format the column as text if any code ends in 0.");
        }

        String title = text(cells.get(Column.TITLE));
        if (title == null) {
            errors.add("Element (the name) is empty.");
        } else if (title.length() > 255) {
            errors.add("Element is longer than 255 characters.");
        }

        Integer level = null;
        String levelText = text(cells.get(Column.LEVEL));
        if (levelText != null) {
            try {
                level = new BigDecimal(levelText).intValueExact();
                if (level < 1) {
                    errors.add("Level must be 1 or more.");
                } else if (code != null && level != code.split("\\.", -1).length) {
                    errors.add("Level " + level + " does not match WBS code " + code + ", which is level "
                            + code.split("\\.", -1).length + ".");
                }
            } catch (NumberFormatException | ArithmeticException e) {
                errors.add("Level \"" + levelText + "\" is not a whole number.");
            }
        }

        String workPackage = limited(text(cells.get(Column.PACKAGE)), 50, "Package", errors);
        String doneBy = limited(text(cells.get(Column.DONE_BY)), 255, "Done by", errors);
        String scheduleId = limited(text(cells.get(Column.SCHEDULE_ID)), 50, "Schedule ID", errors);
        BigDecimal budget = budget(text(cells.get(Column.BUDGET)), errors);

        return new SheetRow(row.getRowNum(), code, level, title, workPackage, doneBy, scheduleId, budget,
                errors, warnings);
    }

    private static String limited(String value, int max, String column, List<String> errors) {
        if (value != null && value.length() > max) {
            errors.add(column + " is longer than " + max + " characters.");
        }
        return value;
    }

    private static BigDecimal budget(String value, List<String> errors) {
        if (value == null) {
            return null;
        }
        String cleaned = value.replaceAll("(?i)rs\\.?|inr|₹|,|\\s", "");
        try {
            BigDecimal amount = new BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP);
            if (amount.signum() < 0) {
                errors.add("Budget cannot be negative.");
                return null;
            }
            if (amount.precision() - amount.scale() > 13) {
                errors.add("Budget is too large.");
                return null;
            }
            return amount;
        } catch (NumberFormatException e) {
            errors.add("Budget \"" + value + "\" is not a number.");
            return null;
        }
    }

    private static boolean isNumber(Cell cell) {
        return cell != null && cell.getType() == org.dhatim.fastexcel.reader.CellType.NUMBER;
    }

    /** The cell as trimmed text, numbers without trailing zeros; null when empty. */
    static String text(Cell cell) {
        if (cell == null) {
            return null;
        }
        String value = switch (cell.getType()) {
            case EMPTY, ERROR -> null;
            case NUMBER -> cell.asNumber().stripTrailingZeros().toPlainString();
            case STRING -> cell.getText();
            default -> cell.getRawValue();
        };
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (cell.getType() == org.dhatim.fastexcel.reader.CellType.FORMULA && looksNumeric(trimmed)) {
            trimmed = new BigDecimal(trimmed).stripTrailingZeros().toPlainString();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean looksNumeric(String s) {
        return s.matches("-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?");
    }

    private static String normalise(String header) {
        if (header == null) {
            return null;
        }
        String n = header.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", "").replaceAll("[^a-z0-9]", "");
        return n.isEmpty() ? null : n;
    }
}
